package biz.brumm.domain.service;

import biz.brumm.config.CronProperties;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.CronJob;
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
 */
public class CronSchedulerService {

    private static final Logger log = LoggerFactory.getLogger(CronSchedulerService.class);

    private final CronJobStore cronJobStore;
    private final CronProperties cronProperties;
    private final PluginHookDispatcher pluginHooks;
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
        this.cronJobStore = cronJobStore;
        this.cronProperties = cronProperties;
        this.pluginHooks = pluginHooks;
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
                executeJob(job);
            }
        }
    }

    /**
     * Führt einen einzelnen Job aus (manuell oder durch Scheduler).
     */
    public void executeJob(CronJob job) {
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
                    Map.of("jobId", job.id(), "name", job.name(), "status", "started", "at", now.toString()));

            // Job aktualisieren
            CronJob updated = job.withLastRun(now, nextRun);
            cronJobStore.save(updated);
            // cron_changed (OpenClaw): beobachtet — Job-Lauf beendet.
            pluginHooks.dispatch("cron_changed",
                    Map.of("jobId", job.id(), "name", job.name(), "status", "finished",
                            "nextRunAt", nextRun.toString()));
            log.info("CronJob '{}' erfolgreich ausgeführt. Nächster Lauf: {}", job.name(), nextRun);
        } catch (Exception e) {
            log.error("Fehler beim Ausführen von CronJob '{}': {}", job.name(), e.getMessage());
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
                Map.of("jobId", saved.id(), "name", saved.name(), "status", "added", "nextRunAt", nextRun.toString()));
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
                Map.of("jobId", job.id(), "name", job.name(), "status", "updated", "nextRunAt", nextRun.toString()));
        return updated;
    }
}
