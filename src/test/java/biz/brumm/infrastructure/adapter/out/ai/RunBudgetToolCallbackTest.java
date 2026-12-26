package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.RunBudget;
import biz.brumm.domain.model.RunBudgetKind;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.service.CallerContextHolder;
import biz.brumm.domain.service.RunBudgetContext;
import biz.brumm.domain.service.RunBudgetExceededException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunBudgetToolCallbackTest {

    @Test
    void withoutActiveBudgetToolRunsUnchanged() {
        CountingTool tool = new CountingTool();
        ToolCallback callback = new BudgetedToolCallback(ToolCallbacks.from(tool)[0]);

        assertThat(callback.getToolDefinition().name()).isEqualTo(CountingTool.NAME);
        assertThat(callback.getToolMetadata()).isNotNull();
        assertThat(callback.call("{}")).contains("ok");
        assertThat(tool.calls.get()).isEqualTo(1);
    }

    @Test
    void activeBudgetCountsToolCallsAndBlocksTheNextOne() {
        CountingTool tool = new CountingTool();
        RunBudget budget = new RunBudget(Duration.ZERO, 1, 0);
        ToolCallback callback = new BudgetedToolCallback(ToolCallbacks.from(tool)[0]);

        try (var _ = RunBudgetContext.activate(budget)) {
            assertThat(callback.call("{}")).contains("ok");
            assertThat(budget.toolCallsUsed()).isEqualTo(1);
            assertThatThrownBy(() -> callback.call("{}"))
                    .isInstanceOfSatisfying(RunBudgetExceededException.class, ex -> {
                        assertThat(ex.kind()).isEqualTo(RunBudgetKind.TOOL_CALLS);
                        assertThat(ex.limit()).isEqualTo(1);
                    });
        }

        assertThat(tool.calls.get()).isEqualTo(1);
        assertThat(RunBudgetContext.current()).isNull();
    }

    @Test
    void callerContextBlocksToolOutsideAllowlist() {
        CountingTool tool = new CountingTool();
        ToolCallback callback = new BudgetedToolCallback(ToolCallbacks.from(tool)[0]);
        CallerContext restricted = new CallerContext("token:k1", Set.of("anderes_tool"), true, true, null);

        String result;
        try (var _ = CallerContextHolder.activate(restricted)) {
            result = callback.call("{}");
        }

        assertThat(result).contains("nicht freigegeben");
        assertThat(tool.calls.get()).isZero();
    }

    @Test
    void callerContextSandboxDeniesShellTool() {
        ShellLikeTool tool = new ShellLikeTool();
        ToolCallback callback = new BudgetedToolCallback(ToolCallbacks.from(tool)[0]);
        CallerContext restricted = new CallerContext("token:k1", null, false, true, null);

        String result;
        try (var _ = CallerContextHolder.activate(restricted)) {
            result = callback.call("{}");
        }

        assertThat(result).contains("nicht freigegeben");
        assertThat(tool.calls.get()).isZero();
    }

    @Test
    void callerContextAllowsToolInsideBounds() {
        CountingTool tool = new CountingTool();
        ToolCallback callback = new BudgetedToolCallback(ToolCallbacks.from(tool)[0]);
        CallerContext allowed = new CallerContext("token:k1", Set.of(CountingTool.NAME), true, true, null);

        String result;
        try (var _ = CallerContextHolder.activate(allowed)) {
            result = callback.call("{}");
        }

        assertThat(result).contains("ok");
        assertThat(tool.calls.get()).isEqualTo(1);
    }

    @Test
    void slowToolIsInterruptedAfterDurationLimit() {
        SlowTool tool = new SlowTool();
        RunBudget budget = new RunBudget(Duration.ofMillis(150), 0, 0);
        ToolCallback callback = new BudgetedToolCallback(ToolCallbacks.from(tool)[0]);

        try (var _ = RunBudgetContext.activate(budget)) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> callback.call("{}"))
                    .isInstanceOfSatisfying(RunBudgetExceededException.class,
                            ex -> assertThat(ex.kind()).isEqualTo(RunBudgetKind.DURATION));
            assertThat(System.nanoTime() - start).isLessThan(Duration.ofSeconds(2).toNanos());
        }

        assertThat(tool.interrupted.get()).isTrue();
        assertThat(tool.calls.get()).isEqualTo(1);
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }

    static final class CountingTool implements AgentTool {

        static final String NAME = "counting_tool";

        private final AtomicInteger calls = new AtomicInteger();

        @Tool(name = NAME, description = "Zaehlt Aufrufe.")
        public String count() {
            calls.incrementAndGet();
            return "ok";
        }
    }

    static final class ShellLikeTool implements AgentTool {

        private final AtomicInteger calls = new AtomicInteger();

        @Tool(name = CallerContext.TOOL_SHELL, description = "Simuliert das Shell-Werkzeug.")
        public String run() {
            calls.incrementAndGet();
            return "ok";
        }
    }

    static final class SlowTool implements AgentTool {

        private final AtomicInteger calls = new AtomicInteger();
        private final AtomicBoolean interrupted = new AtomicBoolean();

        @Tool(name = "slow_tool", description = "Schlaeft bis zum Interrupt.")
        public String slow() {
            calls.incrementAndGet();
            try {
                new CountDownLatch(1).await(5, TimeUnit.SECONDS);
                return "fertig";
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                interrupted.set(true);
                return "unterbrochen";
            }
        }
    }
}
