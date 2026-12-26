package biz.brumm.domain.service;

import biz.brumm.config.RunHistoryProperties;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.model.RunTrajectory;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.port.out.RunHistoryArchive;
import biz.brumm.domain.port.out.RunTrajectoryStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

/**
 * Run-History (P4-27): speichert Trajektorien, setzt ein Speicherbudget in Bytes durch und
 * archiviert abgeschlossene Trajektorien vor der Retention- oder Budget-Loeschung. Zugleich
 * erkennt sie unterbrochene Laeufe nach einem Neustart (P4-30).
 */
@Service
public class RunHistoryService {

    private static final Logger log = LoggerFactory.getLogger(RunHistoryService.class);
    private static final int MAX_ERROR_LENGTH = 2000;
    private static final int MAX_LIMIT = 200;
    private static final int DEFAULT_LIMIT = 50;
    private static final int PRUNE_BATCH = 100;

    private final RunTrajectoryStore store;
    private final RunHistoryProperties properties;
    private final RunHistoryArchive archive;
    private final Clock clock;

    @Autowired
    public RunHistoryService(RunTrajectoryStore store, RunHistoryProperties properties,
                             RunHistoryArchive archive, Clock clock) {
        this.store = store;
        this.properties = properties;
        this.archive = archive;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public RunHistoryService(RunTrajectoryStore store, RunHistoryProperties properties,
                             RunHistoryArchive archive) {
        this(store, properties, archive, Clock.systemUTC());
    }

    /**
     * Legt einen Lauf atomar als RUNNING an.
     *
     * @return {@code false}, wenn die Run-ID bereits existiert (Idempotenzpruefung)
     */
    public boolean tryStart(String runId, RunKind kind, String sessionId, String prompt) {
        RunTrajectory running = new RunTrajectory(runId, kind, sessionId, RunStatus.RUNNING,
                clock.instant(), null, prompt, null, List.of(), 0, TokenUsage.NONE, null);
        return store.insertIfAbsent(running);
    }

    public Optional<RunTrajectory> findById(String runId) {
        return store.findById(runId);
    }

    public List<RunTrajectory> recent(Integer limit) {
        return store.findRecent(normalizeLimit(limit));
    }

    public List<RunTrajectory> findBySession(String sessionId, Integer limit) {
        return store.findBySessionId(sessionId, normalizeLimit(limit));
    }

    /** Schliesst einen Lauf erfolgreich ab und setzt danach Budget/Retention durch. */
    public RunTrajectory complete(String runId, AgentResponse response) {
        RunTrajectory existing = store.findById(runId).orElse(null);
        if (existing == null) {
            log.warn("Run '{}' nicht gefunden; Abschluss wird nicht gespeichert.", runId);
            return null;
        }
        String sessionId = response.sessionId() != null ? response.sessionId() : existing.sessionId();
        RunTrajectory completed = existing.withFinished(RunStatus.COMPLETED, sessionId, response.content(),
                response.toolInvocations(), response.iterations(), response.usage(), null, clock.instant());
        RunTrajectory saved = store.save(completed);
        afterWrite();
        return saved;
    }

    /** Markiert einen Lauf als FAILED (z. B. Provider-Fehler). */
    public RunTrajectory fail(String runId, String errorMessage) {
        RunTrajectory existing = store.findById(runId).orElse(null);
        if (existing == null) {
            return null;
        }
        String error = truncate(errorMessage);
        RunTrajectory failed = existing.withFinished(RunStatus.FAILED, existing.sessionId(), null, List.of(),
                0, TokenUsage.NONE, error, clock.instant());
        RunTrajectory saved = store.save(failed);
        afterWrite();
        return saved;
    }

    /** Markiert nach einem Neustart alle offenen RUNNING-Trajektorien als INTERRUPTED. */
    public int markOrphanedRunningAsInterrupted() {
        int interrupted = store.markRunningAsInterrupted(clock.instant());
        if (interrupted > 0) {
            log.info("{} unterbrochene(r) Agent-Lauf/Laeufe als INTERRUPTED markiert.", interrupted);
        }
        return interrupted;
    }

    /**
     * Setzt das Speicherbudget in Bytes durch: aelteste abgeschlossene Trajektorien werden
     * archiviert und danach geloescht, bis die Gesamtgroesse das Budget einhaelt. Solange
     * nur RUNNING-Trajektorien uebrig sind oder die Archivierung fehlschlaegt, wird nicht
     * geloescht.
     */
    public synchronized int enforceBudget() {
        if (properties.maxBytes() <= 0) {
            return 0;
        }
        int removed = 0;
        while (store.totalSizeBytes() > properties.maxBytes()) {
            List<RunTrajectory> candidates = store.findOldestTerminal(1);
            if (candidates.isEmpty() || !archiveAndDelete(candidates.get(0))) {
                break;
            }
            removed++;
        }
        if (removed > 0) {
            log.info("Run-History-Budget: {} abgeschlossene Trajektorie(n) archiviert und entfernt.", removed);
        }
        return removed;
    }

    /**
     * Entfernt abgeschlossene Trajektorien, die aelter als {@code retentionDays} sind. Jede
     * Trajektorie wird vorher archiviert; schlaegt die Archivierung fehl, bleibt die Zeile
     * erhalten.
     */
    public synchronized int pruneExpired() {
        if (properties.retentionDays() <= 0) {
            return 0;
        }
        Instant cutoff = clock.instant().minus(properties.retentionDays(), ChronoUnit.DAYS);
        int removed = 0;
        for (RunTrajectory candidate : store.findTerminalBefore(cutoff, PRUNE_BATCH)) {
            if (!archiveAndDelete(candidate)) {
                break;
            }
            removed++;
        }
        if (removed > 0) {
            log.info("Run-History-Retention: {} abgelaufene Trajektorie(n) archiviert und entfernt.", removed);
        }
        return removed;
    }

    private void afterWrite() {
        try {
            enforceBudget();
            pruneExpired();
        } catch (RuntimeException e) {
            log.warn("Run-History-Bereinigung fehlgeschlagen: {}", e.getMessage());
        }
    }

    private boolean archiveAndDelete(RunTrajectory trajectory) {
        try {
            archive.archive(trajectory);
            store.deleteById(trajectory.runId());
            return true;
        } catch (IOException | RuntimeException e) {
            log.warn("Trajektorie '{}' konnte nicht archiviert werden und bleibt erhalten: {}",
                    trajectory.runId(), e.getMessage());
            return false;
        }
    }

    private static int normalizeLimit(Integer limit) {
        if (limit == null || limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    private static String truncate(String value) {
        if (value == null || value.length() <= MAX_ERROR_LENGTH) {
            return value;
        }
        return value.substring(0, MAX_ERROR_LENGTH);
    }
}
