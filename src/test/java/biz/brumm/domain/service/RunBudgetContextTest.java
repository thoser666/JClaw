package biz.brumm.domain.service;

import biz.brumm.domain.model.RunBudget;
import biz.brumm.domain.model.RunBudgetKind;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunBudgetContextTest {

    @Test
    void scopeSetsAndClearsBudgetEvenOnException() {
        RunBudget budget = new RunBudget(Duration.ZERO, 10, 0);

        try (RunBudgetContext.Scope _ = RunBudgetContext.activate(budget)) {
            assertThat(RunBudgetContext.current()).isSameAs(budget);
        }

        assertThat(RunBudgetContext.current()).isNull();
    }

    @Test
    void nestedScopeRestoresParentBudget() {
        RunBudget parent = new RunBudget(Duration.ZERO, 10, 0);
        RunBudget child = new RunBudget(Duration.ZERO, 5, 0);

        try (RunBudgetContext.Scope outer = RunBudgetContext.activate(parent)) {
            try (RunBudgetContext.Scope inner = RunBudgetContext.activate(child)) {
                assertThat(RunBudgetContext.current()).isSameAs(child);
            }
            assertThat(RunBudgetContext.current()).isSameAs(parent);
        }

        assertThat(RunBudgetContext.current()).isNull();
    }

    @Test
    void parallelRunsUseIsolatedBudgets() throws Exception {
        RunBudget first = new RunBudget(Duration.ZERO, 1, 0);
        RunBudget second = new RunBudget(Duration.ZERO, 5, 0);
        CountDownLatch started = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        List<RunBudget> observed = new CopyOnWriteArrayList<>();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> firstTask = executor.submit(() ->
                    runInScope(first, started, release, observed));
            Future<?> secondTask = executor.submit(() ->
                    runInScope(second, started, release, observed));
            started.await();
            release.countDown();
            firstTask.get();
            secondTask.get();
        } finally {
            executor.shutdownNow();
        }

        assertThat(observed).containsExactlyInAnyOrder(first, second);
        assertThat(first.toolCallsUsed()).isEqualTo(1);
        assertThat(second.toolCallsUsed()).isEqualTo(1);
        assertThat(RunBudgetContext.current()).isNull();
    }

    @Test
    void sequentialRunsDoNotShareBudget() {
        RunBudget first = new RunBudget(Duration.ZERO, 1, 0);
        try (RunBudgetContext.Scope _ = RunBudgetContext.activate(first)) {
            first.beforeToolCall();
        }
        RunBudget second = new RunBudget(Duration.ZERO, 2, 0);
        try (RunBudgetContext.Scope _ = RunBudgetContext.activate(second)) {
            second.beforeToolCall();
            assertThat(RunBudgetContext.current()).isSameAs(second);
        }
        assertThat(RunBudgetContext.current()).isNull();
        assertThat(first.toolCallsUsed()).isEqualTo(1);
        assertThat(second.toolCallsUsed()).isEqualTo(1);
        assertThatThrownBy(() -> first.beforeToolCall())
                .isInstanceOfSatisfying(RunBudgetExceededException.class,
                        ex -> assertThat(ex.kind()).isEqualTo(RunBudgetKind.TOOL_CALLS));
    }

    private static void runInScope(RunBudget budget, CountDownLatch started, CountDownLatch release,
                                   List<RunBudget> observed) {
        try (RunBudgetContext.Scope _ = RunBudgetContext.activate(budget)) {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            observed.add(RunBudgetContext.current());
            budget.beforeToolCall();
        }
    }
}
