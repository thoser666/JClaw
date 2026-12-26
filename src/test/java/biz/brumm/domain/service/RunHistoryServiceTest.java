package biz.brumm.domain.service;

import biz.brumm.config.RunHistoryProperties;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.model.RunTrajectory;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.model.ToolInvocation;
import biz.brumm.domain.port.out.RunHistoryArchive;
import biz.brumm.domain.port.out.RunTrajectoryStore;
import biz.brumm.infrastructure.adapter.out.persistence.FileRunHistoryArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class RunHistoryServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-26T10:00:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final class InMemoryRunStore implements RunTrajectoryStore {
        private final Map<String, RunTrajectory> runs = new LinkedHashMap<>();

        void seed(RunTrajectory run) {
            runs.put(run.runId(), run);
        }

        @Override
        public boolean insertIfAbsent(RunTrajectory trajectory) {
            if (runs.containsKey(trajectory.runId())) {
                return false;
            }
            runs.put(trajectory.runId(), trajectory);
            return true;
        }

        @Override
        public RunTrajectory save(RunTrajectory trajectory) {
            long size = trajectory.sizeBytes();
            if (size == 0) {
                String payload = String.valueOf(trajectory.prompt()) + trajectory.completion()
                        + trajectory.toolInvocations() + trajectory.error();
                size = Math.max(1, payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            }
            RunTrajectory saved = new RunTrajectory(trajectory.runId(), trajectory.kind(), trajectory.sessionId(),
                    trajectory.status(), trajectory.startedAt(), trajectory.finishedAt(), trajectory.prompt(),
                    trajectory.completion(), trajectory.toolInvocations(), trajectory.iterations(),
                    trajectory.usage(), trajectory.error(), size);
            runs.put(saved.runId(), saved);
            return saved;
        }

        @Override
        public Optional<RunTrajectory> findById(String runId) {
            return Optional.ofNullable(runs.get(runId));
        }

        @Override
        public List<RunTrajectory> findRecent(int limit) {
            return runs.values().stream()
                    .sorted(Comparator.comparing(RunTrajectory::startedAt).reversed())
                    .limit(limit).toList();
        }

        @Override
        public List<RunTrajectory> findBySessionId(String sessionId, int limit) {
            return runs.values().stream()
                    .filter(run -> sessionId.equals(run.sessionId()))
                    .limit(limit).toList();
        }

        @Override
        public long totalSizeBytes() {
            return runs.values().stream().mapToLong(RunTrajectory::sizeBytes).sum();
        }

        @Override
        public int markRunningAsInterrupted(Instant finishedAt) {
            int count = 0;
            for (RunTrajectory run : List.copyOf(runs.values())) {
                if (run.status() == RunStatus.RUNNING) {
                    runs.put(run.runId(), run.withFinished(RunStatus.INTERRUPTED, run.sessionId(), null,
                            List.of(), 0, TokenUsage.NONE, "Neustart", finishedAt));
                    count++;
                }
            }
            return count;
        }

        @Override
        public List<RunTrajectory> findTerminalBefore(Instant cutoff, int limit) {
            return runs.values().stream()
                    .filter(run -> run.status() != RunStatus.RUNNING)
                    .filter(run -> effectiveFinish(run).isBefore(cutoff))
                    .sorted(Comparator.comparing(InMemoryRunStore::effectiveFinish))
                    .limit(limit).toList();
        }

        @Override
        public List<RunTrajectory> findOldestTerminal(int limit) {
            return runs.values().stream()
                    .filter(run -> run.status() != RunStatus.RUNNING)
                    .sorted(Comparator.comparing(InMemoryRunStore::effectiveFinish))
                    .limit(limit).toList();
        }

        @Override
        public void deleteById(String runId) {
            runs.remove(runId);
        }

        private static Instant effectiveFinish(RunTrajectory run) {
            return run.finishedAt() != null ? run.finishedAt() : run.startedAt();
        }
    }

    private static RunTrajectory completed(String runId, String sessionId, Instant finishedAt, long sizeBytes,
                                           RunStatus status) {
        return new RunTrajectory(runId, RunKind.TURN, sessionId, status, finishedAt.minusSeconds(5), finishedAt,
                "Prompt " + runId, "Antwort " + runId, List.of(), 1, TokenUsage.NONE, null, sizeBytes);
    }

    @Test
    void tryStartIsIdempotentAndCompleteStoresTrajectory() {
        InMemoryRunStore store = new InMemoryRunStore();
        RunHistoryService service = new RunHistoryService(store,
                new RunHistoryProperties(1024 * 1024, 30, "./unused"), run -> { }, clock);

        boolean first = service.tryStart("turn-1", RunKind.TURN, "ctx-1", "Frage");
        boolean second = service.tryStart("turn-1", RunKind.TURN, "ctx-1", "Frage");

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(service.findById("turn-1").orElseThrow().status()).isEqualTo(RunStatus.RUNNING);

        AgentResponse response = new AgentResponse("Antwort", NOW, List.of(
                new ToolInvocation("calculate", "{\"expression\":\"2+2\"}", "4")), 2, "ctx-1",
                new TokenUsage(12, 8));
        RunTrajectory completed = service.complete("turn-1", response);

        assertThat(completed.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(completed.completion()).isEqualTo("Antwort");
        assertThat(completed.toolInvocations()).hasSize(1);
        assertThat(completed.iterations()).isEqualTo(2);
        assertThat(completed.usage().totalTokens()).isEqualTo(20);
        assertThat(completed.sizeBytes()).isPositive();
        assertThat(service.findById("turn-1").orElseThrow().toAgentResponse().content()).isEqualTo("Antwort");
    }

    @Test
    void failMarksTrajectoryAsFailedWithError() {
        InMemoryRunStore store = new InMemoryRunStore();
        RunHistoryService service = new RunHistoryService(store,
                new RunHistoryProperties(0, 0, "./unused"), run -> { }, clock);
        service.tryStart("turn-f", RunKind.TURN, null, "Frage");

        RunTrajectory failed = service.fail("turn-f", "Provider nicht erreichbar");

        assertThat(failed.status()).isEqualTo(RunStatus.FAILED);
        assertThat(failed.error()).isEqualTo("Provider nicht erreichbar");
        assertThat(failed.finishedAt()).isEqualTo(NOW);
    }

    @Test
    void enforceBudgetArchivesOldestCompletedTrajectories(@TempDir Path archiveDir) throws IOException {
        InMemoryRunStore store = new InMemoryRunStore();
        store.seed(completed("old-1", "s1", NOW.minusSeconds(30), 40, RunStatus.COMPLETED));
        store.seed(completed("old-2", "s1", NOW.minusSeconds(20), 40, RunStatus.COMPLETED));
        store.seed(completed("new-1", "s1", NOW.minusSeconds(10), 40, RunStatus.COMPLETED));
        store.seed(completed("running-old", "s1", NOW.minusSeconds(40), 0, RunStatus.RUNNING));
        RunHistoryService service = new RunHistoryService(store,
                new RunHistoryProperties(80, 0, archiveDir.toString()),
                new FileRunHistoryArchive(archiveDir), clock);

        int removed = service.enforceBudget();

        assertThat(removed).isEqualTo(1);
        assertThat(store.findById("old-1")).isEmpty();
        assertThat(store.findById("old-2")).isPresent();
        assertThat(store.findById("new-1")).isPresent();
        assertThat(store.findById("running-old")).isPresent();
        Path archived = archiveDir.resolve("old-1.json");
        assertThat(archived).exists();
        assertThat(Files.readString(archived)).contains("\"runId\":\"old-1\"", "Prompt old-1");
    }

    @Test
    void enforceBudgetKeepsRowsWhenArchiveFails() {
        InMemoryRunStore store = new InMemoryRunStore();
        store.seed(completed("old-1", "s1", NOW.minusSeconds(30), 80, RunStatus.COMPLETED));
        RunHistoryArchive failingArchive = trajectory -> {
            throw new IOException("Archiv nicht beschreibbar");
        };
        RunHistoryService service = new RunHistoryService(store,
                new RunHistoryProperties(40, 0, "./unused"), failingArchive, clock);

        int removed = service.enforceBudget();

        assertThat(removed).isZero();
        assertThat(store.findById("old-1")).isPresent();
    }

    @Test
    void pruneExpiredArchivesOldTerminalTrajectoriesOnly(@TempDir Path archiveDir) {
        InMemoryRunStore store = new InMemoryRunStore();
        store.seed(completed("expired", "s1", NOW.minusSeconds(10 * 24 * 3600), 10, RunStatus.COMPLETED));
        store.seed(completed("expired-failed", "s1", NOW.minusSeconds(9 * 24 * 3600), 10, RunStatus.FAILED));
        store.seed(completed("recent", "s1", NOW.minusSeconds(24 * 3600), 10, RunStatus.COMPLETED));
        store.seed(completed("expired-running", "s1", NOW.minusSeconds(10 * 24 * 3600), 10, RunStatus.RUNNING));
        RunHistoryService service = new RunHistoryService(store,
                new RunHistoryProperties(0, 7, archiveDir.toString()),
                new FileRunHistoryArchive(archiveDir), clock);

        int removed = service.pruneExpired();

        assertThat(removed).isEqualTo(2);
        assertThat(store.findById("expired")).isEmpty();
        assertThat(store.findById("expired-failed")).isEmpty();
        assertThat(store.findById("recent")).isPresent();
        assertThat(store.findById("expired-running")).isPresent();
        assertThat(archiveDir.resolve("expired.json")).exists();
        assertThat(archiveDir.resolve("expired-failed.json")).exists();
    }

    @Test
    void markOrphanedRunningAsInterruptedCountsOpenRuns() {
        InMemoryRunStore store = new InMemoryRunStore();
        store.seed(completed("running", "s1", NOW.minusSeconds(5), 0, RunStatus.RUNNING));
        store.seed(completed("done", "s1", NOW.minusSeconds(5), 0, RunStatus.COMPLETED));
        RunHistoryService service = new RunHistoryService(store,
                new RunHistoryProperties(0, 0, "./unused"), run -> { }, clock);

        int interrupted = service.markOrphanedRunningAsInterrupted();

        assertThat(interrupted).isEqualTo(1);
        assertThat(store.findById("running").orElseThrow().status()).isEqualTo(RunStatus.INTERRUPTED);
        assertThat(store.findById("done").orElseThrow().status()).isEqualTo(RunStatus.COMPLETED);
    }
}
