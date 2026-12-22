package biz.brumm.config;

import biz.brumm.domain.model.RunBudget;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Laufzeit-Budget fuer Agent-Laeufe (Issue #50).
 * <p>
 * {@code 0} deaktiviert das jeweilige Limit. Negative Werte werden beim Start abgelehnt.
 */
@ConfigurationProperties(prefix = "jclaw.agent.budget")
public record RunBudgetProperties(Duration maxDuration, int maxToolCalls, long maxTokens) {

    public static final Duration DEFAULT_MAX_DURATION = Duration.ofMinutes(5);
    public static final int DEFAULT_MAX_TOOL_CALLS = 32;
    public static final long DEFAULT_MAX_TOKENS = 0L;

    public RunBudgetProperties {
        maxDuration = maxDuration == null ? DEFAULT_MAX_DURATION : maxDuration;
        if (maxDuration.isNegative()) {
            throw new IllegalArgumentException("jclaw.agent.budget.max-duration darf nicht negativ sein.");
        }
        if (maxToolCalls < 0) {
            throw new IllegalArgumentException("jclaw.agent.budget.max-tool-calls darf nicht negativ sein.");
        }
        if (maxTokens < 0) {
            throw new IllegalArgumentException("jclaw.agent.budget.max-tokens darf nicht negativ sein.");
        }
    }

    public static RunBudgetProperties defaults() {
        return new RunBudgetProperties(DEFAULT_MAX_DURATION, DEFAULT_MAX_TOOL_CALLS, DEFAULT_MAX_TOKENS);
    }

    public RunBudget newBudget() {
        return newBudget(System::nanoTime);
    }

    public RunBudget newBudget(LongSupplier nanoClock) {
        return new RunBudget(maxDuration, maxToolCalls, maxTokens, nanoClock);
    }
}
