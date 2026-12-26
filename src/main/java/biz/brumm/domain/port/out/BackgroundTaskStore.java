package biz.brumm.domain.port.out;

import biz.brumm.domain.model.BackgroundTask;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BackgroundTaskStore {

    BackgroundTask save(BackgroundTask task);

    Optional<BackgroundTask> findById(String id);

    List<BackgroundTask> findBySessionId(String sessionId);

    /**
     * Uebernimmt einen PENDING-Task atomar als RUNNING (P4-30). Liefert nur beim ersten
     * Aufruf {@code true}, damit derselbe Task nicht doppelt ausgefuehrt wird.
     */
    boolean claimPending(String id, Instant startedAt);

    /** Alle noch nie gestarteten Tasks (werden nach einem Neustart fortgesetzt). */
    List<BackgroundTask> findPending();

    /**
     * Markiert nach einem Gateway-Neustart verwaiste RUNNING-Tasks als INTERRUPTED
     * (wiedererkannt, kein erneuter Lauf; P4-30).
     *
     * @return Anzahl der markierten Tasks
     */
    int markOrphanedRunningAsInterrupted(String message);
}
