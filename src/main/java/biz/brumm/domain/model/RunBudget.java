package biz.brumm.domain.model;

import biz.brumm.domain.service.RunBudgetExceededException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * Laufzeit-Budget eines einzelnen Agent-Laufs (Wanduhrzeit, Tool-Aufrufe, Tokens).
 * <p>
 * Die Uhr ist monoton ({@link System#nanoTime()}) und fuer Tests injizierbar. Sub-Agenten
 * teilen dieselbe Instanz und koennen das Elternbudget daher nicht ueberschreiten. Ein Limit
 * von {@code 0} ist deaktiviert.
 */
public final class RunBudget {

    private static final Logger log = LoggerFactory.getLogger(RunBudget.class);

    private final Duration maxDuration;
    private final int maxToolCalls;
    private final long maxTokens;
    private final LongSupplier nanoClock;
    private final long startNanos;
    private final AtomicInteger toolCallsUsed = new AtomicInteger();
    private final AtomicLong tokensUsed = new AtomicLong();
    private final AtomicReference<RunBudgetExceededException> violation = new AtomicReference<>();

    public RunBudget(Duration maxDuration, int maxToolCalls, long maxTokens) {
        this(maxDuration, maxToolCalls, maxTokens, System::nanoTime);
    }

    public RunBudget(Duration maxDuration, int maxToolCalls, long maxTokens, LongSupplier nanoClock) {
        this.maxDuration = Objects.requireNonNull(maxDuration, "maxDuration");
        if (maxDuration.isNegative()) {
            throw new IllegalArgumentException("maxDuration darf nicht negativ sein.");
        }
        if (maxToolCalls < 0) {
            throw new IllegalArgumentException("maxToolCalls darf nicht negativ sein.");
        }
        if (maxTokens < 0) {
            throw new IllegalArgumentException("maxTokens darf nicht negativ sein.");
        }
        this.maxToolCalls = maxToolCalls;
        this.maxTokens = maxTokens;
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
        this.startNanos = nanoClock.getAsLong();
    }

    public Duration maxDuration() {
        return maxDuration;
    }

    public int maxToolCalls() {
        return maxToolCalls;
    }

    public long maxTokens() {
        return maxTokens;
    }

    public int toolCallsUsed() {
        return toolCallsUsed.get();
    }

    public long tokensUsed() {
        return tokensUsed.get();
    }

    public Duration elapsed() {
        return Duration.ofNanos(Math.max(0L, nanoClock.getAsLong() - startNanos));
    }

    public long remainingDurationNanos() {
        if (maxDuration.isZero()) {
            return Long.MAX_VALUE;
        }
        long elapsedNanos = Math.max(0L, nanoClock.getAsLong() - startNanos);
        return Math.max(0L, maxDuration.toNanos() - elapsedNanos);
    }

    /** Prueft das Budget vor einem Modellaufruf. */
    public void beforeModelCall() {
        throwIfViolated();
        checkDuration();
        checkTokens();
    }

    /** Verbucht den Token-Verbrauch eines Modellaufrufs und prueft das Budget danach. */
    public void afterModelCall(long callTokens) {
        if (callTokens > 0) {
            tokensUsed.addAndGet(callTokens);
        }
        throwIfViolated();
        checkDuration();
        checkTokens();
    }

    /**
     * Prueft das Budget vor einem Tool-Aufruf und reserviert genau einen Tool-Aufruf.
     * Ist das Tool-Limit erreicht, wird kein weiterer Aufruf ausgefuehrt.
     */
    public void beforeToolCall() {
        throwIfViolated();
        checkDuration();
        checkTokens();
        if (maxToolCalls == 0) {
            toolCallsUsed.incrementAndGet();
            return;
        }
        while (true) {
            int current = toolCallsUsed.get();
            if (current >= maxToolCalls) {
                throw fail(RunBudgetKind.TOOL_CALLS, maxToolCalls, current);
            }
            if (toolCallsUsed.compareAndSet(current, current + 1)) {
                return;
            }
        }
    }

    /** Prueft das Budget nach einem Tool-Aufruf (Zeit und aufgeschobene Verletzungen). */
    public void afterToolCall() {
        throwIfViolated();
        checkDuration();
    }

    /** Prueft das Restbudget, bevor ein Sub-Agent gestartet wird. */
    public void beforeSubAgentStart() {
        throwIfViolated();
        checkDuration();
        checkTokens();
        int used = toolCallsUsed.get();
        if (maxToolCalls > 0 && used >= maxToolCalls) {
            throw fail(RunBudgetKind.TOOL_CALLS, maxToolCalls, used);
        }
    }

    public boolean isExhausted() {
        if (violation.get() != null || isDurationExceeded()) {
            return true;
        }
        if (maxTokens > 0 && tokensUsed.get() >= maxTokens) {
            return true;
        }
        return maxToolCalls > 0 && toolCallsUsed.get() >= maxToolCalls;
    }

    public void checkDuration() {
        if (!isDurationExceeded()) {
            return;
        }
        long limitMillis = maxDuration.toMillis();
        throw fail(RunBudgetKind.DURATION, limitMillis, Math.max(elapsed().toMillis(), limitMillis));
    }

    /** Beendet den Lauf sofort mit Zeitueberschreitung (z. B. nach einem Watchdog-Abbruch). */
    public void timeLimitExceeded() {
        long limitMillis = maxDuration.toMillis();
        throw fail(RunBudgetKind.DURATION, limitMillis, Math.max(elapsed().toMillis(), limitMillis));
    }

    private boolean isDurationExceeded() {
        return !maxDuration.isZero() && elapsed().compareTo(maxDuration) >= 0;
    }

    private void checkTokens() {
        long used = tokensUsed.get();
        if (maxTokens > 0 && used >= maxTokens) {
            throw fail(RunBudgetKind.TOKENS, maxTokens, used);
        }
    }

    private void throwIfViolated() {
        RunBudgetExceededException existing = violation.get();
        if (existing != null) {
            throw existing;
        }
    }

    private RunBudgetExceededException fail(RunBudgetKind kind, long limit, long used) {
        RunBudgetExceededException candidate = new RunBudgetExceededException(kind, limit, used);
        if (violation.compareAndSet(null, candidate)) {
            log.warn("Agent-Lauf durch Lauf-Budget beendet: {}", candidate.getMessage());
            return candidate;
        }
        return violation.get();
    }
}
