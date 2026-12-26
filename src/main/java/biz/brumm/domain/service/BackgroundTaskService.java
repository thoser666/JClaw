package biz.brumm.domain.service;

import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.BackgroundTask;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.BackgroundTaskStatus;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.port.in.ExecuteTaskUseCase;
import biz.brumm.domain.port.out.BackgroundTaskStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * Startet Agent-Tasks einer Session asynchron im Hintergrund (OpenClaw-Kompatibilität, Punkt P4-08).
 *
 * <p>Der Start persistiert den Task als {@code PENDING} und gibt sofort zurück; die Ausführung
 * läuft über den injizierbaren {@link Executor}. Terminal-Stati sind {@code COMPLETED},
 * {@code FAILED} und {@code INTERRUPTED}. Die Übernahme PENDING→RUNNING ist atomar, damit
 * kein Task doppelt läuft (P4-30); PENDING-Tasks werden nach einem Neustart fortgesetzt,
 * unterbrochene RUNNING-Tasks werden wiedererkannt.</p>
 */
@Service
public class BackgroundTaskService {

    private static final Logger log = LoggerFactory.getLogger(BackgroundTaskService.class);

    private final BackgroundTaskStore store;
    private final ExecuteTaskUseCase executeTaskUseCase;
    private final Executor executor;

    public BackgroundTaskService(BackgroundTaskStore store, ExecuteTaskUseCase executeTaskUseCase, Executor executor) {
        this.store = store;
        this.executeTaskUseCase = executeTaskUseCase;
        this.executor = executor;
    }

    public BackgroundTask start(String sessionId, String prompt) {
        requireNonBlank(sessionId, "Session-ID darf nicht leer sein.");
        requireNonBlank(prompt, "Prompt darf nicht leer sein.");
        CallerContext caller = CallerContextHolder.currentOrDefault();
        BackgroundTask task = new BackgroundTask(UUID.randomUUID().toString(), sessionId, prompt,
                BackgroundTaskStatus.PENDING, null, null, Instant.now(), null, null, caller);
        store.save(task);
        executor.execute(() -> run(task.id()));
        return task;
    }

    /**
     * Führt einen PENDING-Task aus (idempotent: die Übernahme PENDING→RUNNING ist atomar).
     */
    public BackgroundTask run(String id) {
        Optional<BackgroundTask> before = store.findById(id);
        if (before.isEmpty()) {
            log.warn("Background-Task '{}' nicht gefunden, Ausführung übersprungen.", id);
            return null;
        }
        Instant startedAt = Instant.now();
        if (!store.claimPending(id, startedAt)) {
            return store.findById(id).orElse(before.get());
        }
        BackgroundTask task = store.findById(id).orElse(before.get());
        CallerContext caller = task.caller() == null ? CallerContext.system() : task.caller();
        try (var _ = CallerContextHolder.activate(caller)) {
            String result = executeTaskUseCase.handle(
                    new AgentCommand(task.prompt(), task.sessionId(), null, caller,
                            "background:" + task.id(), RunKind.BACKGROUND_TASK)).content();
            return store.save(task.withCompleted(result, Instant.now(), startedAt));
        } catch (RuntimeException ex) {
            log.warn("Background-Task '{}' fehlgeschlagen.", id, ex);
            return store.save(task.withFailed(ex.getMessage(), Instant.now(), startedAt));
        }
    }

    /**
     * Setzt nach einem Gateway-Neustart nie gestartete PENDING-Tasks fort (P4-30). Jeder Task
     * wird erneut über {@link #run(String)} uebernommen; die atomare Uebernahme verhindert
     * doppelte Ausfuehrung.
     *
     * @return die erneut eingeplanten Tasks
     */
    public List<BackgroundTask> resumePending() {
        List<BackgroundTask> pending = store.findPending();
        for (BackgroundTask task : pending) {
            executor.execute(() -> run(task.id()));
        }
        if (!pending.isEmpty()) {
            log.info("{} offene(r) Background-Task(s) nach Neustart fortgesetzt.", pending.size());
        }
        return pending;
    }

    public Optional<BackgroundTask> findById(String id) {
        return store.findById(id);
    }

    public List<BackgroundTask> findBySession(String sessionId) {
        return store.findBySessionId(sessionId);
    }

    private static void requireNonBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
