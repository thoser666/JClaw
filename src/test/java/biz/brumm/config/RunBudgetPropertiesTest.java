package biz.brumm.config;

import biz.brumm.domain.model.RunBudget;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RunBudgetPropertiesTest {

    @Test
    void defaultsMatchIssueDefaults() {
        RunBudgetProperties properties = RunBudgetProperties.defaults();

        assertThat(properties.maxDuration()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.maxToolCalls()).isEqualTo(32);
        assertThat(properties.maxTokens()).isZero();
    }

    @Test
    void nullDurationFallsBackToDefault() {
        RunBudgetProperties properties = new RunBudgetProperties(null, 32, 0);

        assertThat(properties.maxDuration()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void acceptsZeroAsDisabled() {
        assertThatCode(() -> new RunBudgetProperties(Duration.ZERO, 0, 0))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsNegativeValuesAtStartup() {
        Duration negativeDuration = Duration.ofSeconds(-1);
        Duration oneMinute = Duration.ofMinutes(1);
        assertThatThrownBy(() -> new RunBudgetProperties(negativeDuration, 32, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-duration");
        assertThatThrownBy(() -> new RunBudgetProperties(oneMinute, -1, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-tool-calls");
        assertThatThrownBy(() -> new RunBudgetProperties(oneMinute, 32, -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-tokens");
    }

    @Test
    void newBudgetUsesConfiguredLimitsAndClock() {
        AtomicLong nanos = new AtomicLong(100);
        RunBudgetProperties properties = new RunBudgetProperties(Duration.ofSeconds(2), 4, 50);

        RunBudget budget = properties.newBudget(nanos::get);

        assertThat(budget.maxDuration()).isEqualTo(Duration.ofSeconds(2));
        assertThat(budget.maxToolCalls()).isEqualTo(4);
        assertThat(budget.maxTokens()).isEqualTo(50);
        nanos.addAndGet(Duration.ofMillis(500).toNanos());
        assertThat(budget.elapsed()).isEqualTo(Duration.ofMillis(500));
    }
}
