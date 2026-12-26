package biz.brumm.domain.service;

import biz.brumm.domain.model.AutomationRun;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.FollowUp;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.port.out.AutomationRunStore;
import biz.brumm.domain.port.out.FollowUpQueueStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Verwaltet die persistente Follow-up-Queue einer Session (OpenClaw-Kompatibilität, Punkt P4-07).
 *
 * <p>Follow-ups werden nur gespeichert und über ein explizites {@code drain} ausgeführt
 * (Deny-by-Default: nach einem Gateway-Neustart wartet die Queue, bis ein Drain angefordert wird).
 * Jeder Drain legt vor der Ausfuehrung einen dauerhaften Claim an (P4-30): Ein bereits
 * abgeschlossener oder durch Neustart unterbrochener Follow-up wird wiedererkannt und nicht
 * erneut ausgefuehrt.</p>
 */
@Service
public class FollowUpQueueService {

    private static final Logger log = LoggerFactory.getLogger(FollowUpQueueService.class);
    private static final String CLAIM_PREFIX = "followup:";

    private final FollowUpQueueStore store;
    private final FollowUpExecutor executor;
    private final AutomationRunStore automationRunStore;

    @Autowired
    public FollowUpQueueService(FollowUpQueueStore store, FollowUpExecutor executor,
                                AutomationRunStore automationRunStore) {
        this.store = store;
        this.executor = executor;
        this.automationRunStore = automationRunStore;
    }

    public FollowUpQueueService(FollowUpQueueStore store, FollowUpExecutor executor) {
        this(store, executor, null);
    }

    public FollowUp enqueue(String sessionId, String prompt) {
        requireNonBlank(sessionId, "Session-ID darf nicht leer sein.");
        requireNonBlank(prompt, "Prompt darf nicht leer sein.");
        return store.enqueue(new FollowUp(UUID.randomUUID().toString(), sessionId, prompt, Instant.now(), null,
                CallerContextHolder.currentOrDefault()));
    }

    public List<FollowUp> pending(String sessionId) {
        return store.findPendingBySessionId(sessionId);
    }

    public Optional<FollowUp> findById(String id) {
        return store.findById(id);
    }

    /**
     * Führt alle offenen Follow-ups der Session aus und markiert sie als zugestellt.
     * Ein fehlschlagender Follow-up bleibt in der Queue und blockiert die übrigen nicht.
     * Ein wiedererkannter (bereits abgeschlossener oder unterbrochener) Follow-up wird ohne
     * erneuten Executor-Aufruf als zugestellt markiert.
     *
     * @return die erfolgreich zugestellten Follow-ups
     */
    public List<FollowUp> drain(String sessionId) {
        List<FollowUp> pending = store.findPendingBySessionId(sessionId);
        List<FollowUp> delivered = new ArrayList<>();
        Instant now = Instant.now();
        for (FollowUp followUp : pending) {
            FollowUp result = processDrain(sessionId, followUp, now);
            if (result != null) {
                delivered.add(result);
            }
        }
        return delivered;
    }

    private FollowUp processDrain(String sessionId, FollowUp followUp, Instant now) {
        String claimKey = claimKey(followUp.id());
        if (!claimForDrain(claimKey, followUp.id())) {
            return recognizeExistingClaim(claimKey) ? markRecognized(followUp, now) : null;
        }
        return executeFollowUp(sessionId, followUp, claimKey, now);
    }

    private FollowUp markRecognized(FollowUp followUp, Instant now) {
        log.info("Follow-Up '{}' wurde bereits zugestellt oder vor einem Neustart unterbrochen; "
                + "kein erneuter Lauf.", followUp.id());
        return store.markDelivered(followUp.id(), now);
    }

    private FollowUp executeFollowUp(String sessionId, FollowUp followUp, String claimKey, Instant now) {
        CallerContext caller = followUp.caller() == null ? CallerContext.system() : followUp.caller();
        boolean executed = false;
        try (var _ = CallerContextHolder.activate(caller)) {
            executor.execute(sessionId, followUp.prompt());
            executed = true;
            if (automationRunStore != null) {
                automationRunStore.finish(claimKey, RunStatus.COMPLETED, Instant.now());
            }
            return store.markDelivered(followUp.id(), now);
        } catch (RuntimeException ex) {
            if (!executed && automationRunStore != null) {
                automationRunStore.release(claimKey);
            }
            log.warn("Follow-Up '{}' konnte nicht ausgeführt werden und bleibt in der Queue.", followUp.id(), ex);
            return null;
        }
    }

    private boolean claimForDrain(String claimKey, String followUpId) {
        if (automationRunStore == null) {
            return true;
        }
        return automationRunStore.claim(new AutomationRun(claimKey, RunKind.FOLLOW_UP, followUpId,
                RunStatus.RUNNING, Instant.now(), null));
    }

    private boolean recognizeExistingClaim(String claimKey) {
        if (automationRunStore == null) {
            return false;
        }
        return automationRunStore.findById(claimKey)
                .map(run -> run.status() == RunStatus.COMPLETED || run.status() == RunStatus.INTERRUPTED)
                .orElse(false);
    }

    private static String claimKey(String followUpId) {
        return CLAIM_PREFIX + followUpId;
    }

    public void cancel(String id) {
        store.deleteById(id);
    }

    private static void requireNonBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
