package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.model.RunTrajectory;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.model.ToolInvocation;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class H2RunTrajectoryStoreTest {

    @Autowired
    private H2RunTrajectoryStore store;

    private RunTrajectory running(String runId, String sessionId, Instant startedAt) {
        return new RunTrajectory(runId, RunKind.TURN, sessionId, RunStatus.RUNNING, startedAt, null,
                "Prompt " + runId, null, List.of(), 0, TokenUsage.NONE, null);
    }

    @Test
    void insertIfAbsentRejectsDuplicateRunId() {
        Instant now = Instant.now();
        assertThat(store.insertIfAbsent(running("run-dup", "s1", now))).isTrue();
        assertThat(store.insertIfAbsent(running("run-dup", "s1", now))).isFalse();
    }

    @Test
    void saveUpdatesTrajectoryWithPayloadAndSize() {
        Instant now = Instant.now();
        store.insertIfAbsent(running("run-save", "s1", now));
        RunTrajectory done = new RunTrajectory("run-save", RunKind.TURN, "s1", RunStatus.COMPLETED,
                now, now.plusSeconds(2), "Frage", "Antwort", List.of(
                        new ToolInvocation("calculate", "{\"expression\":\"2+2\"}", "4")),
                2, new TokenUsage(10, 20), null);
        store.save(done);

        RunTrajectory loaded = store.findById("run-save").orElseThrow();
        assertThat(loaded.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(loaded.completion()).isEqualTo("Antwort");
        assertThat(loaded.toolInvocations()).containsExactly(
                new ToolInvocation("calculate", "{\"expression\":\"2+2\"}", "4"));
        assertThat(loaded.iterations()).isEqualTo(2);
        assertThat(loaded.usage()).isEqualTo(new TokenUsage(10, 20));
        assertThat(loaded.sizeBytes()).isPositive();
        assertThat(store.totalSizeBytes()).isEqualTo(loaded.sizeBytes());
    }

    @Test
    void findsRecentAndBySessionNewestFirst() {
        Instant now = Instant.now();
        store.save(new RunTrajectory("old", RunKind.TURN, "s1", RunStatus.COMPLETED, now.minusSeconds(60),
                now.minusSeconds(59), "A", "1", List.of(), 1, TokenUsage.NONE, null));
        store.save(new RunTrajectory("new", RunKind.TURN, "s1", RunStatus.COMPLETED, now,
                now.plusSeconds(1), "B", "2", List.of(), 1, TokenUsage.NONE, null));
        store.save(new RunTrajectory("other", RunKind.TURN, "s2", RunStatus.COMPLETED, now.minusSeconds(5),
                now.minusSeconds(4), "C", "3", List.of(), 1, TokenUsage.NONE, null));

        assertThat(store.findRecent(2)).extracting(RunTrajectory::runId).containsExactly("new", "other");
        assertThat(store.findBySessionId("s1", 10)).extracting(RunTrajectory::runId).containsExactly("new", "old");
    }

    @Test
    void markRunningAsInterruptedOnlyTouchesOpenRuns() {
        Instant now = Instant.parse("2026-12-26T10:00:00Z");
        store.insertIfAbsent(running("run-open", "s1", now));
        store.save(new RunTrajectory("run-done", RunKind.TURN, "s1", RunStatus.COMPLETED, now, now,
                "P", "A", List.of(), 1, TokenUsage.NONE, null));

        int interrupted = store.markRunningAsInterrupted(now.plusSeconds(5));

        assertThat(interrupted).isEqualTo(1);
        assertThat(store.findById("run-open").orElseThrow().status()).isEqualTo(RunStatus.INTERRUPTED);
        assertThat(store.findById("run-open").orElseThrow().finishedAt()).isEqualTo(now.plusSeconds(5));
        assertThat(store.findById("run-done").orElseThrow().status()).isEqualTo(RunStatus.COMPLETED);
    }

    @Test
    void terminalQueriesExcludeRunningRunsAndDeleteWorks() {
        Instant now = Instant.now();
        store.save(new RunTrajectory("old-term", RunKind.TURN, "s1", RunStatus.COMPLETED, now.minusSeconds(100),
                now.minusSeconds(90), "A", "1", List.of(), 1, TokenUsage.NONE, null));
        store.save(new RunTrajectory("new-term", RunKind.TURN, "s1", RunStatus.FAILED, now.minusSeconds(10),
                now.minusSeconds(5), "B", null, List.of(), 0, TokenUsage.NONE, "Fehler"));
        store.insertIfAbsent(running("open", "s1", now.minusSeconds(200)));

        assertThat(store.findOldestTerminal(10)).extracting(RunTrajectory::runId).containsExactly("old-term", "new-term");
        assertThat(store.findTerminalBefore(now.minusSeconds(50), 10))
                .extracting(RunTrajectory::runId).containsExactly("old-term");

        store.deleteById("old-term");
        assertThat(store.findById("old-term")).isEmpty();
    }
}
