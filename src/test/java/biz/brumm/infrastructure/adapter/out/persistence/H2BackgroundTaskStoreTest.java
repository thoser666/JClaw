package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.BackgroundTask;
import biz.brumm.domain.model.BackgroundTaskStatus;
import biz.brumm.domain.model.CallerContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class H2BackgroundTaskStoreTest {

    @Autowired
    private H2BackgroundTaskStore store;

    private BackgroundTask pendingTask(String id, String sessionId, Instant now) {
        return new BackgroundTask(id, sessionId, "Prompt", BackgroundTaskStatus.PENDING, null, null, now, null, null);
    }

    @Test
    void saveAndFindById() {
        Instant now = Instant.now();
        store.save(pendingTask("bt1", "s1", now));

        Optional<BackgroundTask> found = store.findById("bt1");

        assertThat(found).isPresent();
        assertThat(found.get().sessionId()).isEqualTo("s1");
        assertThat(found.get().status()).isEqualTo(BackgroundTaskStatus.PENDING);
    }

    @Test
    void findBySessionIdOrdersNewestFirst() {
        Instant now = Instant.now();
        store.save(pendingTask("bt-old", "s1", now.minusSeconds(60)));
        store.save(pendingTask("bt-new", "s1", now));

        List<BackgroundTask> tasks = store.findBySessionId("s1");

        assertThat(tasks).extracting(BackgroundTask::id).containsExactly("bt-new", "bt-old");
    }

    @Test
    void saveAndFindPreservesCallerContext() {
        Instant now = Instant.now();
        CallerContext caller = new CallerContext("token:k1", Set.of("readFile"), false, false, Set.of("ch-1"));
        store.save(new BackgroundTask("bt-caller", "s1", "Prompt", BackgroundTaskStatus.PENDING,
                null, null, now, null, null, caller));

        BackgroundTask found = store.findById("bt-caller").orElseThrow();

        assertThat(found.caller()).isEqualTo(caller);
    }

    @Test
    void findByIdReturnsEmptyForMissing() {
        assertThat(store.findById("nonexistent")).isEmpty();
    }

    @Test
    void saveUpdatesExistingTask() {
        Instant now = Instant.now();
        store.save(pendingTask("bt-upd", "s1", now));

        store.save(new BackgroundTask("bt-upd", "s1", "Prompt", BackgroundTaskStatus.FAILED,
                null, "Kaputt", now, null, now));

        BackgroundTask updated = store.findById("bt-upd").orElseThrow();
        assertThat(updated.status()).isEqualTo(BackgroundTaskStatus.FAILED);
        assertThat(updated.error()).isEqualTo("Kaputt");
    }

    @Test
    void markOrphanedRunningAsInterruptedFlipsAndCounts() {
        Instant now = Instant.now();
        store.save(new BackgroundTask("bt-run", "s1", "Prompt", BackgroundTaskStatus.RUNNING, null, null, now, now, null));
        store.save(pendingTask("bt-pend", "s1", now));

        int recovered = store.markOrphanedRunningAsInterrupted("Neustart");

        assertThat(recovered).isEqualTo(1);
        BackgroundTask interrupted = store.findById("bt-run").orElseThrow();
        assertThat(interrupted.status()).isEqualTo(BackgroundTaskStatus.INTERRUPTED);
        assertThat(interrupted.error()).isEqualTo("Neustart");
        assertThat(interrupted.status().isTerminal()).isTrue();
        assertThat(store.findById("bt-pend").orElseThrow().status()).isEqualTo(BackgroundTaskStatus.PENDING);
    }

    @Test
    void claimPendingIsAtomicAndIdempotent() {
        Instant now = Instant.now();
        store.save(pendingTask("bt-claim", "s1", now));

        boolean first = store.claimPending("bt-claim", now);
        boolean second = store.claimPending("bt-claim", now);

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(store.findById("bt-claim").orElseThrow().status()).isEqualTo(BackgroundTaskStatus.RUNNING);
    }

    @Test
    void findPendingReturnsOnlyPendingTasks() {
        Instant now = Instant.now();
        store.save(pendingTask("bt-p", "s1", now));
        store.save(new BackgroundTask("bt-done", "s1", "Prompt", BackgroundTaskStatus.COMPLETED, "ok", null,
                now, now, now));

        assertThat(store.findPending()).extracting(BackgroundTask::id).containsExactly("bt-p");
    }
}