package biz.brumm.domain.service;

import biz.brumm.config.CronProperties;
import biz.brumm.domain.model.AutomationRun;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.CronJob;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.port.out.AutomationRunStore;
import biz.brumm.domain.port.out.CronJobStore;
import biz.brumm.domain.port.out.PluginHookDispatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Scheduler für Cron-Jobs. Prüft in konfiguriertem Intervall auf fällige Jobs
 * und führt deren Prompt über den AiProviderPort aus.
 *
 * <p>Geplante Laeufe sind idempotent (P4-30): Vor der Ausfuehrung wird ein dauerhafter Claim
 * mit Schluessel {@code cron:<jobId>:<geplanter Zeitpunkt>} angelegt. Existiert der Claim
 * bereits (z. B. nach einem Neustart), wird der Lauf wiedererkannt, der Plan fortgeschrieben
 * und die Listener nicht erneut aufgerufen. Manuelle Laeufe erhalten jedes Mal einen neuen
 * Schluessel und werden damit weiterhin bei jedem Aufruf ausgefuehrt.</p>
 */
public class CronSchedulerService {

    private static final Logger log = LoggerFactory.getLogger(CronSchedulerService.class);
    private static final String CRON_KEY_PREFIX = "cron:";
    private static final String META_JOB_ID = "jobId";
    private static final String META_NAME = "name";
    private static final String META_STATUS = "status";
    private static final String META_NEXT_RUN_AT = "nextRunAt";

    private final CronJobStore cronJobStore;
    private final CronProperties cronProperties;
    private final PluginHookDispatcher pluginHooks;
    private final AutomationRunStore automationRunStore;
    private final List<CronJobListener> listeners = new ArrayList<>();

    /**
     * Listener für Cron-Job-Ausführungen (z.B. für Agent-Integration).
     */
    @FunctionalInterface
    public interface CronJobListener {
        void onExecute(String prompt, String contextId);

        /** Variante mit dem geerbten Aufrufer-Kontext des Jobs (P4-31). */
        default void onExecute(String prompt, String contextId, CallerContext caller) {
            onExecute(prompt, contextId);
        }
    }

    public CronSchedulerService(CronJobStore cronJobStore, CronProperties cronProperties,
                                PluginHookDispatcher pluginHooks) {
        this(cronJobStore, cronProperties, pluginHooks, null);
    }

    public CronSchedulerService(CronJobStore cronJobStore, CronProperties cronProperties,
                                PluginHookDispatcher pluginHooks, AutomationRunStore automationRunStore) {
        this.cronJobStore = cronJobStore;
        this.cronProperties = cronProperties;
        this.pluginHooks = pluginHooks;
        this.automationRunStore = automationRunStore;
    }

    public void addListener(CronJobListener listener) {
        listeners.add(listener);
    }

    /**
     * Haupt-Scheduler-Methode. Muss periodisch aufgerufen werden (z.B. via ScheduledExecutorService).
     */
    public void checkAndExecute() {
        if (!cronProperties.enabled()) {
            return;
        }

        Instant now = Instant.now();
        List<CronJob> enabledJobs = cronJobStore.findEnabled();
        // cron_reconciled (OpenClaw): beobachtet nach dem Erheben der fälligen/aktiven Jobs.
        pluginHooks.dispatch("cron_reconciled",
                Map.of("activeJobs", enabledJobs.size(), "checkedAt", now.toString()));

        for (CronJob job : enabledJobs) {
            if (job.nextRunAt() != null && job.nextRunAt().isBefore(now)) {
                executeScheduledJob(job, now);
            }
        }
    }

    /**
     * Führt einen einzelnen Job aus (manuell oder durch Scheduler).
     */
    public void executeJob(CronJob job) {
        if (automationRunStore == null) {
            executeClaimedJob(job, null);
            return;
        }
        String runKey = CRON_KEY_PREFIX + job.id() + ":manual:" + UUID.randomUUID();
        boolean claimed = automationRunStore.claim(new AutomationRun(runKey, RunKind.CRON_JOB, job.id(),
                RunStatus.RUNNING, Instant.now(), null));
        if (claimed) {
            executeClaimedJob(job, runKey);
        }
    }

    private void executeScheduledJob(CronJob job, Instant now) {
        Instant scheduledFor = job.nextRunAt() != null ? job.nextRunAt() : now;
        String runKey = CRON_KEY_PREFIX + job.id() + ":" + scheduledFor.toEpochMilli();
        if (automationRunStore == null) {
            executeClaimedJob(job, null);
            return;
        }
        boolean claimed;
        try {
            claimed = automationRunStore.claim(new AutomationRun(runKey, RunKind.CRON_JOB, job.id(),
                    RunStatus.RUNNING, now, null));
        } catch (RuntimeException e) {
            log.error("CronJob '{}' uebersprungen: Claim fuer '{}' nicht moeglich: {}", job.name(), runKey, e.getMessage());
            return;
        }
        if (!claimed) {
            recognizeExistingRun(job, scheduledFor, runKey, now);
            return;
        }
        executeClaimedJob(job, runKey);
    }

    private void recognizeExistingRun(CronJob job, Instant scheduledFor, String runKey, Instant now) {
        AutomationRun existing = automationRunStore.findById(runKey).orElse(null);
        String status = existing == null ? "UNBEKANNT" : existing.status().name();
        Instant nextRun = CronExpression.parse(job.cronExpression()).nextExecutionAfter(now);
        CronJob updated = job.withLastRun(scheduledFor, nextRun);
        cronJobStore.save(updated);
        // cron_changed (OpenClaw): beobachtet — Lauf wurde als bereits erfasst wiedererkannt.
        pluginHooks.dispatch("cron_changed",
                Map.of(META_JOB_ID, job.id(), META_NAME, job.name(), META_STATUS, "recognized",
                        META_NEXT_RUN_AT, nextRun.toString()));
        log.info("CronJob '{}' fuer {} bereits erfasst (Status {}); kein erneuter Lauf. Naechster Lauf: {}",
                job.name(), scheduledFor, status, nextRun);
    }

    private void executeClaimedJob(CronJob job, String runKey) {
        log.info("CronJob '{}' wird ausgeführt.", job.name());

        Instant now = Instant.now();
        CallerContext caller = job.caller() == null ? CallerContext.system() : job.caller();
        try (var _ = CallerContextHolder.activate(caller)) {
            // Nächsten Lauf berechnen
            CronExpression expr = CronExpression.parse(job.cronExpression());
            Instant nextRun = expr.nextExecutionAfter(now);

            // Listeners benachrichtigen (mit dem geerbten Aufrufer-Kontext des Jobs)
            for (CronJobListener listener : listeners) {
                try {
                    listener.onExecute(job.prompt(), job.contextId(), caller);
                } catch (Exception e) {
                    log.error("Fehler beim Ausführen von CronJob '{}' (Listener): {}", job.name(), e.getMessage());
                }
            }

            // cron_changed (OpenClaw): beobachtet — Job-Lauf gestartet.
            pluginHooks.dispatch("cron_changed",
                    Map.of(META_JOB_ID, job.id(), META_NAME, job.name(), META_STATUS, "started",
                            "at", now.toString()));

            // Job aktualisieren
            CronJob updated = job.withLastRun(now, nextRun);
            cronJobStore.save(updated);
            finishClaim(runKey, RunStatus.COMPLETED);
            // cron_changed (OpenClaw): beobachtet — Job-Lauf beendet.
            pluginHooks.dispatch("cron_changed",
                    Map.of(META_JOB_ID, job.id(), META_NAME, job.name(), META_STATUS, "finished",
                            META_NEXT_RUN_AT, nextRun.toString()));
            log.info("CronJob '{}' erfolgreich ausgeführt. Nächster Lauf: {}", job.name(), nextRun);
        } catch (Exception e) {
            finishClaim(runKey, RunStatus.FAILED);
            log.error("Fehler beim Ausführen von CronJob '{}': {}", job.name(), e.getMessage());
        }
    }

    private void finishClaim(String runKey, RunStatus status) {
        if (automationRunStore == null || runKey == null) {
            return;
        }
        try {
            automationRunStore.finish(runKey, status, Instant.now());
        } catch (RuntimeException e) {
            log.warn("Claim '{}' konnte nicht als {} markiert werden: {}", runKey, status, e.getMessage());
        }
    }

    /**
     * Erstellt einen neuen Cron-Job mit berechneter nextRunAt-Zeit.
     */
    public CronJob createJob(String name, String cronExpression, String prompt, String contextId) {
        CronExpression expr = CronExpression.parse(cronExpression);
        Instant now = Instant.now();
        Instant nextRun = expr.nextExecutionAfter(now);

        CronJob job = new CronJob(
                UUID.randomUUID().toString(),
                name,
                cronExpression,
                prompt,
                contextId,
                true,
                null,
                nextRun,
                now,
                CallerContextHolder.currentOrDefault());

        CronJob saved = cronJobStore.save(job);
        // cron_changed (OpenClaw): beobachtet — neuer Job angelegt.
        pluginHooks.dispatch("cron_changed",
                Map.of(META_JOB_ID, saved.id(), META_NAME, saved.name(), META_STATUS, "added",
                        META_NEXT_RUN_AT, nextRun.toString()));
        return saved;
    }

    /**
     * Aktualisiert die nextRunAt-Zeit eines Jobs nach einem Update.
     */
    public CronJob recalculateNextRun(CronJob job) {
        Instant now = Instant.now();
        Instant nextRun = CronExpression.parse(job.cronExpression()).nextExecutionAfter(now);
        CronJob updated = job.withNextRun(nextRun);
        // cron_changed (OpenClaw): beobachtet — Job-Plan aktualisiert.
        pluginHooks.dispatch("cron_changed",
                Map.of(META_JOB_ID, job.id(), META_NAME, job.name(), META_STATUS, "updated",
                        META_NEXT_RUN_AT, nextRun.toString()));
        return updated;
    }
}
