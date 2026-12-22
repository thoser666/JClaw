package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.domain.model.RunBudget;
import biz.brumm.domain.service.RunBudgetContext;
import biz.brumm.domain.service.RunBudgetExceededException;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Umhuellt jeden Tool-Callback mit der Pruefung des aktiven {@link RunBudget}.
 * <p>
 * Vor dem Aufruf wird genau ein Tool-Aufruf reserviert. Bei Zeitueberschreitung unterbricht
 * ein Watchdog den laufenden Aufruf nach Moeglichkeit (best effort) per Thread-Interrupt.
 */
final class BudgetedToolCallback implements ToolCallback {

    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "run-budget-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    private final ToolCallback delegate;

    BudgetedToolCallback(ToolCallback delegate) {
        this.delegate = delegate;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(String toolInput) {
        return callWithBudget(() -> delegate.call(toolInput));
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        return callWithBudget(() -> delegate.call(toolInput, toolContext));
    }

    private String callWithBudget(Callable<String> action) {
        RunBudget budget = RunBudgetContext.current();
        if (budget == null) {
            return callUnchecked(action);
        }
        budget.beforeToolCall();
        Thread currentThread = Thread.currentThread();
        AtomicBoolean fired = new AtomicBoolean(false);
        AtomicBoolean active = new AtomicBoolean(true);
        Object lock = new Object();
        ScheduledFuture<?> watchdog = scheduleWatchdog(budget, currentThread, fired, active, lock);
        try {
            String result = action.call();
            budget.afterToolCall();
            return result;
        } catch (RunBudgetExceededException e) {
            throw e;
        } catch (Exception e) {
            if (fired.get()) {
                budget.timeLimitExceeded();
            }
            budget.afterToolCall();
            if (e instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException("Tool-Aufruf fehlgeschlagen: " + e.getMessage(), e);
        } finally {
            synchronized (lock) {
                active.set(false);
                if (watchdog != null) {
                    watchdog.cancel(false);
                }
            }
            if (fired.get()) {
                Thread.interrupted();
            }
        }
    }

    private ScheduledFuture<?> scheduleWatchdog(RunBudget budget, Thread currentThread,
                                                AtomicBoolean fired, AtomicBoolean active, Object lock) {
        long remaining = budget.remainingDurationNanos();
        if (remaining == Long.MAX_VALUE) {
            return null;
        }
        return WATCHDOG.schedule(() -> {
            synchronized (lock) {
                if (active.get()) {
                    fired.set(true);
                    currentThread.interrupt();
                }
            }
        }, remaining, TimeUnit.NANOSECONDS);
    }

    private static String callUnchecked(Callable<String> action) {
        try {
            return action.call();
        } catch (RuntimeException runtimeException) {
            throw runtimeException;
        } catch (Exception e) {
            throw new IllegalStateException("Tool-Aufruf fehlgeschlagen: " + e.getMessage(), e);
        }
    }
}
