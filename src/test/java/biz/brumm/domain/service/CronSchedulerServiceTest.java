package biz.brumm.domain.service;

import biz.brumm.config.CronProperties;
import biz.brumm.domain.model.AutomationRun;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.CronJob;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.port.out.AutomationRunStore;
import biz.brumm.domain.port.out.CronJobStore;
import biz.brumm.domain.port.out.PluginHookDispatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CronSchedulerServiceTest {

    @Mock
    private CronJobStore cronJobStore;

    private CronSchedulerService schedulerService;

    private CronProperties cronProperties;

    private final PluginHookDispatcher pluginHooks = PluginHookDispatcher.noop();

    @BeforeEach
    void setUp() {
        cronProperties = CronProperties.of(true, 60, 3);
        schedulerService = new CronSchedulerService(cronJobStore, cronProperties, pluginHooks);
    }

    @Test
    void createJobCalculatesNextRunAndSaves() {
        when(cronJobStore.save(any(CronJob.class))).thenAnswer(inv -> inv.getArgument(0));

        CronJob saved = schedulerService.createJob("Test", "0 */6 * * *", "Prompt", "ctx-1");

        assertThat(saved.id()).isNotBlank();
        assertThat(saved.name()).isEqualTo("Test");
        assertThat(saved.cronExpression()).isEqualTo("0 */6 * * *");
        assertThat(saved.prompt()).isEqualTo("Prompt");
        assertThat(saved.contextId()).isEqualTo("ctx-1");
        assertThat(saved.enabled()).isTrue();
        assertThat(saved.nextRunAt()).isNotNull();

        verify(cronJobStore).save(any(CronJob.class));
    }

    @Test
    void executeJobCallsListenersAndSaves() {
        AtomicBoolean listenerCalled = new AtomicBoolean(false);
        AtomicReference<String> receivedPrompt = new AtomicReference<>();
        schedulerService.addListener((prompt, contextId) -> {
            listenerCalled.set(true);
            receivedPrompt.set(prompt);
        });

        Instant future = Instant.now().plusSeconds(3600);
        CronJob job = new CronJob("1", "Test", "0 */6 * * *", "Test prompt", "ctx-1",
                true, null, future, Instant.now());
        when(cronJobStore.save(any())).thenReturn(job);

        schedulerService.executeJob(job);

        assertThat(listenerCalled.get()).isTrue();
        assertThat(receivedPrompt.get()).isEqualTo("Test prompt");
        verify(cronJobStore).save(any(CronJob.class));
    }

    @Test
    void checkAndExecuteRunsDueJobs() {
        Instant past = Instant.now().minusSeconds(10);
        CronJob dueJob = new CronJob("1", "Due", "0 */6 * * *", "Prompt", null,
                true, null, past, Instant.now());
        when(cronJobStore.findEnabled()).thenReturn(List.of(dueJob));
        when(cronJobStore.save(any())).thenReturn(dueJob);

        schedulerService.checkAndExecute();

        verify(cronJobStore).save(any(CronJob.class));
    }

    @Test
    void checkAndExecuteSkipsFutureJobs() {
        Instant future = Instant.now().plusSeconds(3600);
        CronJob futureJob = new CronJob("1", "Future", "0 */6 * * *", "Prompt", null,
                true, null, future, Instant.now());
        when(cronJobStore.findEnabled()).thenReturn(List.of(futureJob));

        schedulerService.checkAndExecute();

        verify(cronJobStore, never()).save(any());
    }

    @Test
    void recalculateNextRunUpdatesNextRunAt() {
        CronJob job = new CronJob("1", "Test", "0 */6 * * *", "Prompt", null,
                true, null, null, Instant.now());
        CronJob updated = schedulerService.recalculateNextRun(job);

        assertThat(updated.nextRunAt()).isNotNull();
        assertThat(updated.nextRunAt()).isAfter(Instant.now().minusSeconds(1));
    }

    @Test
    void createJobStoresCurrentCallerContext() {
        when(cronJobStore.save(any(CronJob.class))).thenAnswer(inv -> inv.getArgument(0));
        CallerContext restricted = new CallerContext("token:k1", Set.of("readFile"), false, false, Set.of("ch-1"));
        CronJob saved;

        try (var _ = CallerContextHolder.activate(restricted)) {
            saved = schedulerService.createJob("Test", "0 */6 * * *", "Prompt", "ctx-1");
        }

        assertThat(saved.caller()).isEqualTo(restricted);
    }

    @Test
    void executeJobActivatesStoredCallerContextForListeners() {
        CallerContext restricted = new CallerContext("token:k1", Set.of("readFile"), false, false, Set.of("ch-1"));
        AtomicReference<CallerContext> seenByListener = new AtomicReference<>();
        schedulerService.addListener((prompt, ctx) -> seenByListener.set(CallerContextHolder.current()));
        Instant future = Instant.now().plusSeconds(3600);
        CronJob job = new CronJob("1", "Test", "0 */6 * * *", "P", null,
                true, null, future, Instant.now(), restricted);
        when(cronJobStore.save(any())).thenReturn(job);

        schedulerService.executeJob(job);

        assertThat(seenByListener.get()).isEqualTo(restricted);
        assertThat(CallerContextHolder.current()).isNull();
    }

    @Test
    void legacyJobWithoutCallerRunsAsSystem() {
        AtomicReference<CallerContext> seenByListener = new AtomicReference<>();
        schedulerService.addListener((prompt, ctx) -> seenByListener.set(CallerContextHolder.current()));
        Instant future = Instant.now().plusSeconds(3600);
        CronJob job = new CronJob("1", "Test", "0 */6 * * *", "P", null,
                true, null, future, Instant.now());
        when(cronJobStore.save(any())).thenReturn(job);

        schedulerService.executeJob(job);

        assertThat(seenByListener.get()).isEqualTo(CallerContext.system());
        assertThat(CallerContextHolder.current()).isNull();
    }

    @Test
    void scheduledRunIsIdempotentAcrossRepeatedChecks() {
        InMemoryAutomationRunStore runs = new InMemoryAutomationRunStore();
        CronSchedulerService idempotent = new CronSchedulerService(cronJobStore, cronProperties, pluginHooks, runs);
        AtomicInteger calls = new AtomicInteger();
        idempotent.addListener((prompt, contextId) -> calls.incrementAndGet());
        Instant past = Instant.now().minusSeconds(10);
        CronJob dueJob = new CronJob("1", "Due", "0 */6 * * *", "Prompt", null,
                true, null, past, Instant.now());
        List<CronJob> saved = new ArrayList<>();
        when(cronJobStore.findEnabled()).thenReturn(List.of(dueJob));
        when(cronJobStore.save(any())).thenAnswer(inv -> {
            CronJob job = inv.getArgument(0);
            saved.add(job);
            return job;
        });

        idempotent.checkAndExecute();
        idempotent.checkAndExecute();

        assertThat(calls.get()).isEqualTo(1);
        assertThat(saved).hasSize(2);
        assertThat(saved.get(1).nextRunAt()).isAfter(Instant.now().minusSeconds(1));
        assertThat(runs.findById("cron:1:" + past.toEpochMilli()).orElseThrow().status())
                .isEqualTo(RunStatus.COMPLETED);
    }

    @Test
    void interruptedScheduledRunIsRecognizedWithoutListenerCall() {
        InMemoryAutomationRunStore runs = new InMemoryAutomationRunStore();
        CronSchedulerService idempotent = new CronSchedulerService(cronJobStore, cronProperties, pluginHooks, runs);
        AtomicInteger calls = new AtomicInteger();
        idempotent.addListener((prompt, contextId) -> calls.incrementAndGet());
        Instant past = Instant.now().minusSeconds(10);
        String key = "cron:1:" + past.toEpochMilli();
        runs.claim(new AutomationRun(key, RunKind.CRON_JOB, "1", RunStatus.RUNNING, past, null));
        runs.markRunningAsInterrupted(Instant.now());
        CronJob dueJob = new CronJob("1", "Due", "0 */6 * * *", "Prompt", null,
                true, null, past, Instant.now());
        when(cronJobStore.findEnabled()).thenReturn(List.of(dueJob));
        when(cronJobStore.save(any())).thenAnswer(inv -> inv.getArgument(0));

        idempotent.checkAndExecute();

        assertThat(calls.get()).isZero();
        verify(cronJobStore).save(argThat(job -> job.nextRunAt().isAfter(Instant.now().minusSeconds(1))));
        assertThat(runs.findById(key).orElseThrow().status()).isEqualTo(RunStatus.INTERRUPTED);
    }

    @Test
    void manualExecuteStillRunsEveryTime() {
        InMemoryAutomationRunStore runs = new InMemoryAutomationRunStore();
        CronSchedulerService idempotent = new CronSchedulerService(cronJobStore, cronProperties, pluginHooks, runs);
        AtomicInteger calls = new AtomicInteger();
        idempotent.addListener((prompt, contextId) -> calls.incrementAndGet());
        Instant future = Instant.now().plusSeconds(3600);
        CronJob job = new CronJob("1", "Test", "0 */6 * * *", "P", null,
                true, null, future, Instant.now());
        when(cronJobStore.save(any())).thenAnswer(inv -> inv.getArgument(0));

        idempotent.executeJob(job);
        idempotent.executeJob(job);

        assertThat(calls.get()).isEqualTo(2);
        assertThat(runs.findRecent(10)).hasSize(2);
    }

    @Test
    void addListenerIsCalledOnExecute() {
        List<String> calls = new ArrayList<>();
        schedulerService.addListener((prompt, ctx) -> calls.add(prompt));
        schedulerService.addListener((prompt, ctx) -> calls.add("second:" + prompt));

        Instant future = Instant.now().plusSeconds(3600);
        CronJob job = new CronJob("1", "Test", "0 */6 * * *", "P", null,
                true, null, future, Instant.now());
        when(cronJobStore.save(any())).thenReturn(job);

        schedulerService.executeJob(job);

        assertThat(calls).containsExactly("P", "second:P");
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
