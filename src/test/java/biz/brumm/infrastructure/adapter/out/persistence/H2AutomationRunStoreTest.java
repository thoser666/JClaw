package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.AutomationRun;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class H2AutomationRunStoreTest {

    @Autowired
    private H2AutomationRunStore store;

    private AutomationRun claim(String key, Instant startedAt, RunStatus status) {
        return new AutomationRun(key, RunKind.CRON_JOB, "job-1", status, startedAt, null);
    }

    @Test
    void claimIsAtomicAndOnlySucceedsOnce() {
        Instant now = Instant.now();

        boolean first = store.claim(claim("cron:job-1:1", now, RunStatus.RUNNING));
        boolean second = store.claim(claim("cron:job-1:1", now, RunStatus.RUNNING));

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(store.findById("cron:job-1:1")).isPresent();
    }

    @Test
    void finishAndReleaseUpdateClaim() {
        Instant now = Instant.parse("2026-12-26T10:00:00Z");
        store.claim(claim("cron:job-1:2", now, RunStatus.RUNNING));

        store.finish("cron:job-1:2", RunStatus.COMPLETED, now.plusSeconds(1));

        AutomationRun finished = store.findById("cron:job-1:2").orElseThrow();
        assertThat(finished.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(finished.finishedAt()).isEqualTo(now.plusSeconds(1));

        store.release("cron:job-1:2");
        assertThat(store.findById("cron:job-1:2")).isEmpty();
    }

    @Test
    void markRunningAsInterruptedOnlyTouchesRunningClaims() {
        Instant now = Instant.now();
        store.claim(claim("run-a", now, RunStatus.RUNNING));
        store.claim(claim("run-b", now, RunStatus.COMPLETED));

        int interrupted = store.markRunningAsInterrupted(now.plusSeconds(3));

        assertThat(interrupted).isEqualTo(1);
        assertThat(store.findById("run-a").orElseThrow().status()).isEqualTo(RunStatus.INTERRUPTED);
        assertThat(store.findById("run-b").orElseThrow().status()).isEqualTo(RunStatus.COMPLETED);
    }

    @Test
    void findRecentAndDeleteTerminalBefore() {
        Instant now = Instant.now();
        store.claim(new AutomationRun("old", RunKind.FOLLOW_UP, "f1", RunStatus.COMPLETED,
                now.minusSeconds(100), now.minusSeconds(90)));
        store.claim(new AutomationRun("recent", RunKind.FOLLOW_UP, "f2", RunStatus.COMPLETED,
                now.minusSeconds(10), now.minusSeconds(5)));
        store.claim(new AutomationRun("open", RunKind.FOLLOW_UP, "f3", RunStatus.RUNNING,
                now.minusSeconds(200), null));

        assertThat(store.findRecent(2)).extracting(AutomationRun::runKey).containsExactly("recent", "old");
        int removed = store.deleteTerminalBefore(now.minusSeconds(50));
        assertThat(removed).isEqualTo(1);
        assertThat(store.findById("old")).isEmpty();
        assertThat(store.findById("recent")).isPresent();
        assertThat(store.findById("open")).isPresent();
    }
}
