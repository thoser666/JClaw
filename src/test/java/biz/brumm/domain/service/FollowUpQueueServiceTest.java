package biz.brumm.domain.service;

import biz.brumm.domain.model.AutomationRun;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.FollowUp;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.port.out.AutomationRunStore;
import biz.brumm.domain.port.out.FollowUpQueueStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FollowUpQueueServiceTest {

    private final FollowUpQueueStore store = mock(FollowUpQueueStore.class);
    private final FollowUpExecutor executor = mock(FollowUpExecutor.class);
    private final FollowUpQueueService service = new FollowUpQueueService(store, executor);

    private FollowUp pending(String id) {
        return new FollowUp(id, "s1", "Fasse zusammen", Instant.parse("2026-09-01T08:00:00Z"), null);
    }

    @Test
    void enqueuePersistsFollowUp() {
        when(store.enqueue(any(FollowUp.class))).thenAnswer(invocation -> invocation.getArgument(0));

        FollowUp enqueued = service.enqueue("s1", "Fasse zusammen");

        verify(store).enqueue(enqueued);
        assertThat(enqueued.id()).isNotBlank();
        assertThat(enqueued.deliveredAt()).isNull();
    }

    @Test
    void enqueueRejectsBlankPrompt() {
        assertThatThrownBy(() -> service.enqueue("s1", "  "))
                .isInstanceOf(IllegalArgumentException.class);
        verify(store, never()).enqueue(any(FollowUp.class));
    }

    @Test
    void pendingReturnsOnlyOpenFollowUps() {
        when(store.findPendingBySessionId("s1")).thenReturn(List.of(pending("f1")));

        assertThat(service.pending("s1")).extracting(FollowUp::id).containsExactly("f1");
    }

    @Test
    void drainExecutesAndMarksDelivered() {
        FollowUp f1 = pending("f1");
        when(store.findPendingBySessionId("s1")).thenReturn(List.of(f1));
        when(store.markDelivered(eq("f1"), any(Instant.class))).thenReturn(f1.withDelivered(Instant.now()));

        List<FollowUp> delivered = service.drain("s1");

        verify(executor).execute("s1", "Fasse zusammen");
        verify(store).markDelivered(eq("f1"), any(Instant.class));
        assertThat(delivered).extracting(FollowUp::id).containsExactly("f1");
    }

    @Test
    void drainKeepsPendingOnExecutorFailure() {
        FollowUp f1 = pending("f1");
        when(store.findPendingBySessionId("s1")).thenReturn(List.of(f1));
        doThrow(new RuntimeException("Agent fehlgeschlagen"))
                .when(executor).execute("s1", "Fasse zusammen");

        List<FollowUp> delivered = service.drain("s1");

        verify(store, never()).markDelivered(eq("f1"), any(Instant.class));
        assertThat(delivered).isEmpty();
    }

    @Test
    void drainContinuesAfterFailedFollowUp() {
        FollowUp f1 = pending("f1");
        FollowUp f2 = new FollowUp("f2", "s1", "Anderes Thema", Instant.parse("2026-09-01T08:00:00Z"), null);
        when(store.findPendingBySessionId("s1")).thenReturn(List.of(f1, f2));
        doThrow(new RuntimeException("fehlgeschlagen"))
                .when(executor).execute("s1", "Fasse zusammen");
        when(store.markDelivered(eq("f2"), any(Instant.class))).thenReturn(f2.withDelivered(Instant.now()));

        List<FollowUp> delivered = service.drain("s1");

        verify(store, never()).markDelivered(eq("f1"), any(Instant.class));
        assertThat(delivered).extracting(FollowUp::id).containsExactly("f2");
    }

    @Test
    void enqueueCapturesCallerAndDrainRestoresIt() {
        CallerContext restricted = new CallerContext("token:k1", Set.of("readFile"), false, false, Set.of("ch-1"));
        when(store.enqueue(any(FollowUp.class))).thenAnswer(invocation -> invocation.getArgument(0));
        FollowUp enqueued;
        try (var _ = CallerContextHolder.activate(restricted)) {
            enqueued = service.enqueue("s1", "Fasse zusammen");
        }
        assertThat(enqueued.caller()).isEqualTo(restricted);

        AtomicReference<CallerContext> activeDuringDrain = new AtomicReference<>();
        FollowUpQueueService draining = new FollowUpQueueService(store,
                (sessionId, prompt) -> activeDuringDrain.set(CallerContextHolder.current()));
        when(store.findPendingBySessionId("s1")).thenReturn(List.of(enqueued));
        when(store.markDelivered(eq(enqueued.id()), any(Instant.class)))
                .thenReturn(enqueued.withDelivered(Instant.now()));

        draining.drain("s1");

        assertThat(activeDuringDrain.get()).isEqualTo(restricted);
        assertThat(CallerContextHolder.current()).isNull();
    }

    @Test
    void drainRecognizesCompletedClaimWithoutExecutingAgain() {
        InMemoryAutomationRunStore runs = new InMemoryAutomationRunStore();
        FollowUpQueueService idempotent = new FollowUpQueueService(store, executor, runs);
        FollowUp f1 = pending("f1");
        runs.claim(new AutomationRun("followup:f1", RunKind.FOLLOW_UP, "f1", RunStatus.RUNNING, Instant.now(), null));
        runs.finish("followup:f1", RunStatus.COMPLETED, Instant.now());
        when(store.findPendingBySessionId("s1")).thenReturn(List.of(f1));
        when(store.markDelivered(eq("f1"), any(Instant.class))).thenReturn(f1.withDelivered(Instant.now()));

        List<FollowUp> delivered = idempotent.drain("s1");

        verify(executor, never()).execute("s1", "Fasse zusammen");
        verify(store).markDelivered(eq("f1"), any(Instant.class));
        assertThat(delivered).extracting(FollowUp::id).containsExactly("f1");
    }

    @Test
    void drainRecognizesInterruptedClaimWithoutExecutingAgain() {
        InMemoryAutomationRunStore runs = new InMemoryAutomationRunStore();
        FollowUpQueueService idempotent = new FollowUpQueueService(store, executor, runs);
        FollowUp f1 = pending("f1");
        runs.claim(new AutomationRun("followup:f1", RunKind.FOLLOW_UP, "f1", RunStatus.RUNNING, Instant.now(), null));
        runs.markRunningAsInterrupted(Instant.now());
        when(store.findPendingBySessionId("s1")).thenReturn(List.of(f1));
        when(store.markDelivered(eq("f1"), any(Instant.class))).thenReturn(f1.withDelivered(Instant.now()));

        List<FollowUp> delivered = idempotent.drain("s1");

        verify(executor, never()).execute("s1", "Fasse zusammen");
        verify(store).markDelivered(eq("f1"), any(Instant.class));
        assertThat(delivered).extracting(FollowUp::id).containsExactly("f1");
    }

    @Test
    void drainRecordsCompletedClaimAndReleasesFailedClaimForRetry() {
        InMemoryAutomationRunStore runs = new InMemoryAutomationRunStore();
        FollowUpQueueService idempotent = new FollowUpQueueService(store, executor, runs);
        FollowUp f1 = pending("f1");
        when(store.findPendingBySessionId("s1")).thenReturn(List.of(f1));
        when(store.markDelivered(eq("f1"), any(Instant.class))).thenReturn(f1.withDelivered(Instant.now()));
        doThrow(new RuntimeException("Agent fehlgeschlagen"))
                .doNothing()
                .when(executor).execute("s1", "Fasse zusammen");

        idempotent.drain("s1");
        assertThat(runs.findById("followup:f1")).isEmpty();

        List<FollowUp> delivered = idempotent.drain("s1");

        assertThat(delivered).extracting(FollowUp::id).containsExactly("f1");
        assertThat(runs.findById("followup:f1").orElseThrow().status()).isEqualTo(RunStatus.COMPLETED);
    }

    @Test
    void cancelDeletesFollowUp() {
        service.cancel("f1");

        verify(store).deleteById("f1");
    }

    private static final class InMemoryAutomationRunStore implements AutomationRunStore {
        private final Map<String, AutomationRun> runs = new LinkedHashMap<>();

        @Override
        public boolean claim(AutomationRun run) {
            if (runs.containsKey(run.runKey())) {
                return false;
            }
            runs.put(run.runKey(), run);
            return true;
        }

        @Override
        public void finish(String runKey, RunStatus status, Instant finishedAt) {
            AutomationRun run = runs.get(runKey);
            if (run != null) {
                runs.put(runKey, new AutomationRun(run.runKey(), run.kind(), run.refId(), status,
                        run.startedAt(), finishedAt));
            }
        }

        @Override
        public void release(String runKey) {
            runs.remove(runKey);
        }

        @Override
        public Optional<AutomationRun> findById(String runKey) {
            return Optional.ofNullable(runs.get(runKey));
        }

        @Override
        public List<AutomationRun> findRecent(int limit) {
            return runs.values().stream()
                    .sorted(Comparator.comparing(AutomationRun::startedAt).reversed())
                    .limit(limit).toList();
        }

        @Override
        public int markRunningAsInterrupted(Instant finishedAt) {
            int count = 0;
            for (AutomationRun run : List.copyOf(runs.values())) {
                if (run.status() == RunStatus.RUNNING) {
                    runs.put(run.runKey(), new AutomationRun(run.runKey(), run.kind(), run.refId(),
                            RunStatus.INTERRUPTED, run.startedAt(), finishedAt));
                    count++;
                }
            }
            return count;
        }

        @Override
        public int deleteTerminalBefore(Instant cutoff) {
            int removed = 0;
            for (AutomationRun run : List.copyOf(runs.values())) {
                Instant finish = run.finishedAt() != null ? run.finishedAt() : run.startedAt();
                if (run.status() != RunStatus.RUNNING && finish.isBefore(cutoff)) {
                    runs.remove(run.runKey());
                    removed++;
                }
            }
            return removed;
        }
    }
}