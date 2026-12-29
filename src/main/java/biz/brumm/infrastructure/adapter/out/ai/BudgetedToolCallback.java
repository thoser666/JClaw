package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.RunBudget;
import biz.brumm.domain.model.ToolApprovalGateResult;
import biz.brumm.domain.port.out.TelemetryPort;
import biz.brumm.domain.service.CallerContextHolder;
import biz.brumm.domain.service.RunBudgetContext;
import biz.brumm.domain.service.RunBudgetExceededException;
import biz.brumm.domain.service.ToolApprovalService;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Umhuellt jeden Tool-Callback mit der Pruefung des aktiven {@link RunBudget},
 * dem Taint-Freigabe-Gate (Issue #61) und einem Telemetrie-Span fuer jeden Tool-Aufruf.
 * <p>
 * Vor dem Aufruf wird genau ein Tool-Aufruf reserviert. Bei Zeitueberschreitung unterbricht
 * ein Watchdog den laufenden Aufruf nach Moeglichkeit (best effort) per Thread-Interrupt.
 * Bestehende Grenzen (Tool-Policy, {@link CallerContext}, Budget, Hooks) greifen vor dem Gate.
 */
final class BudgetedToolCallback implements ToolCallback {

    private static final String ATTR_OUTCOME = "outcome";
    private static final String ATTR_TOOL = "tool";
    private static final String ATTR_DURATION = "duration.ms";
    private static final String CONTENT_ARGUMENTS = "content.tool.arguments";
    private static final String CONTENT_RESULT = "content.tool.result";
    private static final String EVENT_TOOL_CALL = "tool.call";
    private static final String SUCCESS = "success";
    private static final String ERROR = "error";
    private static final String BUDGET = "budget";
    private static final String BLOCKED = "blocked";

    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "run-budget-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    private final ToolCallback delegate;
    private final TelemetryPort telemetry;
    private final ToolApprovalService approvalService;
    private final boolean readOnlyHint;

    BudgetedToolCallback(ToolCallback delegate) {
        this(delegate, TelemetryPort.noop(), null, false);
    }

    BudgetedToolCallback(ToolCallback delegate, TelemetryPort telemetry) {
        this(delegate, telemetry, null, false);
    }

    BudgetedToolCallback(ToolCallback delegate, TelemetryPort telemetry, ToolApprovalService approvalService,
                         boolean readOnlyHint) {
        this.delegate = delegate;
        this.telemetry = telemetry == null ? TelemetryPort.noop() : telemetry;
        this.approvalService = approvalService;
        this.readOnlyHint = readOnlyHint;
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
        return callWithBudget(toolInput, () -> delegate.call(toolInput));
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        return callWithBudget(toolInput, () -> delegate.call(toolInput, toolContext));
    }

    private String callWithBudget(String toolInput, Callable<String> action) {
        String toolName = delegate.getToolDefinition().name();
        long start = System.nanoTime();
        TelemetryPort.SpanHandle span = telemetry.startToolCall(toolName);
        String outcome = SUCCESS;
        String resultValue = null;
        RunBudget budget = RunBudgetContext.current();
        Watchdog watchdog = null;
        ToolApprovalGateResult gate = null;
        try {
            CallerContext caller = CallerContextHolder.current();
            if (caller != null && !caller.allowsTool(toolName)) {
                outcome = BLOCKED;
                return "Werkzeug '" + toolName + "' ist fuer den Aufrufer nicht freigegeben "
                        + "(Rechte des urspruenglichen Aufrufers). Der Aufruf wurde nicht ausgefuehrt.";
            }
            if (budget != null) {
                budget.beforeToolCall();
                watchdog = Watchdog.start(budget, Thread.currentThread());
            }
            gate = checkTaintApproval(toolName, toolInput);
            if (gate != null && !gate.allowed()) {
                outcome = BLOCKED;
                resultValue = gate.message();
                if (budget != null) {
                    budget.afterToolCall();
                }
                return gate.message();
            }
            String result = action.call();
            if (budget != null) {
                budget.afterToolCall();
            }
            resultValue = result;
            recordApprovalExecution(gate, true);
            return result;
        } catch (RunBudgetExceededException e) {
            outcome = BUDGET;
            span.setError(e);
            throw e;
        } catch (Exception e) {
            recordApprovalExecution(gate, false);
            if (watchdog != null && watchdog.fired()) {
                outcome = BUDGET;
                span.setError(null);
                budget.timeLimitExceeded();
            } else {
                outcome = ERROR;
                span.setError(e);
            }
            if (budget != null) {
                budget.afterToolCall();
            }
            if (e instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException("Tool-Aufruf fehlgeschlagen: " + e.getMessage(), e);
        } finally {
            if (watchdog != null) {
                watchdog.close();
            }
            long elapsed = System.nanoTime() - start;
            span.setAttribute(ATTR_OUTCOME, outcome);
            span.setContent(CONTENT_ARGUMENTS, toolInput);
            if (resultValue != null) {
                span.setContent(CONTENT_RESULT, resultValue);
            }
            telemetry.recordToolCall(toolName, outcome, elapsed);
            Map<String, Object> attrs = new LinkedHashMap<>();
            attrs.put(ATTR_TOOL, toolName);
            attrs.put(ATTR_OUTCOME, outcome);
            attrs.put(ATTR_DURATION, elapsed / 1_000_000.0);
            Map<String, String> content = new LinkedHashMap<>();
            if (toolInput != null) {
                content.put(CONTENT_ARGUMENTS, toolInput);
            }
            if (resultValue != null) {
                content.put(CONTENT_RESULT, resultValue);
            }
            TelemetryPort.LogLevel level = SUCCESS.equals(outcome)
                    ? TelemetryPort.LogLevel.INFO : TelemetryPort.LogLevel.WARN;
            telemetry.logEvent(level, EVENT_TOOL_CALL, attrs, content);
            span.end();
        }
    }

    private ToolApprovalGateResult checkTaintApproval(String toolName, String toolInput) {
        if (approvalService == null) {
            return null;
        }
        return approvalService.authorize(toolName, toolInput, readOnlyHint);
    }

    private void recordApprovalExecution(ToolApprovalGateResult gate, boolean success) {
        if (approvalService != null) {
            approvalService.recordExecution(gate, success);
        }
    }

    /** Unterbricht den laufenden Tool-Aufruf nach Moeglichkeit, sobald das Zeitlimit erreicht ist. */
    private static final class Watchdog implements AutoCloseable {

        private final Object monitor = new Object();
        private final AtomicBoolean active = new AtomicBoolean(true);
        private final AtomicBoolean fired = new AtomicBoolean(false);
        private final ScheduledFuture<?> future;

        private Watchdog(RunBudget budget, Thread currentThread) {
            long remaining = budget.remainingDurationNanos();
            if (remaining == Long.MAX_VALUE) {
                this.future = null;
                return;
            }
            this.future = WATCHDOG.schedule(() -> trigger(currentThread), remaining, TimeUnit.NANOSECONDS);
        }

        static Watchdog start(RunBudget budget, Thread currentThread) {
            return new Watchdog(budget, currentThread);
        }

        private void trigger(Thread currentThread) {
            synchronized (monitor) {
                if (active.get()) {
                    fired.set(true);
                    currentThread.interrupt();
                }
            }
        }

        boolean fired() {
            return fired.get();
        }

        @Override
        public void close() {
            synchronized (monitor) {
                active.set(false);
                if (future != null) {
                    future.cancel(false);
                }
            }
            if (fired.get()) {
                Thread.interrupted();
            }
        }
    }
}
