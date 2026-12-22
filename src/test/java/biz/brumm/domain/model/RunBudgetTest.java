package biz.brumm.domain.model;

import biz.brumm.domain.service.RunBudgetExceededException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunBudgetTest {

    private final AtomicLong nanos = new AtomicLong();

    private RunBudget budget(Duration duration, int toolCalls, long tokens) {
        return new RunBudget(duration, toolCalls, tokens, nanos::get);
    }

    @Test
    void toolLimitAllowsExactlyConfiguredNumberOfCalls() {
        RunBudget budget = budget(Duration.ZERO, 2, 0);

        budget.beforeToolCall();
        budget.beforeToolCall();
        budget.afterToolCall();

        assertThat(budget.toolCallsUsed()).isEqualTo(2);
        assertThatThrownBy(budget::beforeToolCall)
                .isInstanceOfSatisfying(RunBudgetExceededException.class, ex -> {
                    assertThat(ex.kind()).isEqualTo(RunBudgetKind.TOOL_CALLS);
                    assertThat(ex.limit()).isEqualTo(2);
                    assertThat(ex.used()).isEqualTo(2);
                    assertThat(ex.getMessage()).contains("Lauf-Budget", "TOOL_CALLS", "2");
                });
        assertThat(budget.toolCallsUsed()).isEqualTo(2);
    }

    @Test
    void tokenLimitBlocksNextModelCallAndNamesLimitAndUsage() {
        RunBudget budget = budget(Duration.ZERO, 0, 100);

        budget.beforeModelCall();
        budget.afterModelCall(60);
        budget.beforeModelCall();

        assertThatThrownBy(() -> budget.afterModelCall(40))
                .isInstanceOfSatisfying(RunBudgetExceededException.class, ex -> {
                    assertThat(ex.kind()).isEqualTo(RunBudgetKind.TOKENS);
                    assertThat(ex.limit()).isEqualTo(100);
                    assertThat(ex.used()).isEqualTo(100);
                    assertThat(ex.getMessage()).contains("Lauf-Budget", "TOKENS", "100");
                });
        assertThatThrownBy(budget::beforeModelCall)
                .isInstanceOf(RunBudgetExceededException.class);
    }

    @Test
    void durationLimitBlocksBeforeModelAndToolCalls() {
        RunBudget budget = budget(Duration.ofSeconds(1), 0, 0);
        budget.beforeModelCall();
        budget.beforeToolCall();
        nanos.set(Duration.ofSeconds(1).toNanos());

        assertThatThrownBy(budget::beforeModelCall)
                .isInstanceOfSatisfying(RunBudgetExceededException.class, ex -> {
                    assertThat(ex.kind()).isEqualTo(RunBudgetKind.DURATION);
                    assertThat(ex.limit()).isEqualTo(1000);
                    assertThat(ex.used()).isEqualTo(1000);
                    assertThat(ex.getMessage()).contains("Lauf-Budget", "DURATION", "1000", "ms");
                });
        assertThatThrownBy(budget::beforeToolCall)
                .isInstanceOf(RunBudgetExceededException.class);
        assertThat(budget.toolCallsUsed()).isEqualTo(1);
    }

    @Test
    void afterModelCallDetectsDurationOverrun() {
        RunBudget budget = budget(Duration.ofMillis(500), 0, 0);
        nanos.set(Duration.ofMillis(700).toNanos());

        assertThatThrownBy(() -> budget.afterModelCall(0))
                .isInstanceOfSatisfying(RunBudgetExceededException.class, ex -> {
                    assertThat(ex.kind()).isEqualTo(RunBudgetKind.DURATION);
                    assertThat(ex.used()).isEqualTo(700);
                });
    }

    @Test
    void zeroDisablesAllLimits() {
        RunBudget budget = budget(Duration.ZERO, 0, 0);

        assertThatCode(() -> {
            for (int i = 0; i < 100; i++) {
                budget.beforeModelCall();
                budget.beforeToolCall();
                budget.afterToolCall();
                budget.afterModelCall(10_000);
            }
        }).doesNotThrowAnyException();
        nanos.set(Duration.ofDays(30).toNanos());
        assertThatCode(budget::beforeModelCall).doesNotThrowAnyException();
        assertThat(budget.toolCallsUsed()).isEqualTo(100);
        assertThat(budget.tokensUsed()).isEqualTo(1_000_000);
        assertThat(budget.remainingDurationNanos()).isEqualTo(Long.MAX_VALUE);
        assertThat(budget.isExhausted()).isFalse();
    }

    @Test
    void subAgentStartRequiresRemainingBudget() {
        RunBudget exhaustedByTools = budget(Duration.ZERO, 1, 0);
        exhaustedByTools.beforeToolCall();
        assertThatThrownBy(exhaustedByTools::beforeSubAgentStart)
                .isInstanceOfSatisfying(RunBudgetExceededException.class,
                        ex -> assertThat(ex.kind()).isEqualTo(RunBudgetKind.TOOL_CALLS));

        RunBudget exhaustedByTime = budget(Duration.ofSeconds(1), 0, 0);
        nanos.set(Duration.ofSeconds(2).toNanos());
        assertThatThrownBy(exhaustedByTime::beforeSubAgentStart)
                .isInstanceOfSatisfying(RunBudgetExceededException.class,
                        ex -> assertThat(ex.kind()).isEqualTo(RunBudgetKind.DURATION));

        RunBudget open = budget(Duration.ofSeconds(10), 2, 100);
        assertThatCode(open::beforeSubAgentStart).doesNotThrowAnyException();
    }

    @Test
    void remainingDurationTracksMonotonicClock() {
        RunBudget budget = budget(Duration.ofSeconds(2), 0, 0);
        assertThat(budget.remainingDurationNanos()).isEqualTo(Duration.ofSeconds(2).toNanos());

        nanos.set(Duration.ofMillis(750).toNanos());
        assertThat(budget.remainingDurationNanos()).isEqualTo(Duration.ofMillis(1250).toNanos());

        nanos.set(Duration.ofSeconds(5).toNanos());
        assertThat(budget.remainingDurationNanos()).isZero();
    }

    @Test
    void rejectsNegativeLimits() {
        Duration negativeDuration = Duration.ofSeconds(-1);
        assertThatThrownBy(() -> new RunBudget(negativeDuration, 0, 0, nanos::get))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RunBudget(Duration.ZERO, -1, 0, nanos::get))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RunBudget(Duration.ZERO, 0, -1, nanos::get))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
