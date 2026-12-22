package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.port.out.TelemetryPort;
import biz.brumm.domain.service.RunBudgetExceededException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Umhuelle einen Modellaufruf mit Span, Metriken und strukturiertem Log.
 * Fehler werden als Span-Fehler markiert; Inhalte werden hier nicht uebergeben.
 */
final class ModelCallTelemetry {

    private static final String ATTR_OUTCOME = "outcome";
    private static final String ATTR_PROVIDER = "provider";
    private static final String ATTR_DURATION = "duration.ms";
    private static final String TOKENS_PROMPT = "tokens.prompt";
    private static final String TOKENS_COMPLETION = "tokens.completion";
    private static final String TOKENS_TOTAL = "tokens.total";
    private static final String SUCCESS = "success";
    private static final String ERROR = "error";
    private static final String BUDGET = "budget";
    private static final String EVENT = "model.call";

    private ModelCallTelemetry() {
    }

    static <T> T call(TelemetryPort telemetry, String provider, Supplier<T> action,
                      Function<T, TokenUsage> usageExtractor) {
        long start = System.nanoTime();
        TelemetryPort.SpanHandle span = telemetry.startModelCall(provider);
        String outcome = SUCCESS;
        TokenUsage usage = TokenUsage.NONE;
        try {
            T result = action.get();
            if (usageExtractor != null) {
                TokenUsage extracted = usageExtractor.apply(result);
                if (extracted != null) {
                    usage = extracted;
                }
            }
            setTokenAttributes(span, usage);
            return result;
        } catch (RunBudgetExceededException e) {
            outcome = BUDGET;
            span.setError(e);
            throw e;
        } catch (RuntimeException | Error e) {
            outcome = ERROR;
            span.setError(e);
            throw e;
        } finally {
            long elapsed = System.nanoTime() - start;
            span.setAttribute(ATTR_OUTCOME, outcome);
            telemetry.recordModelCall(provider, outcome, elapsed, usage);
            Map<String, Object> attrs = new LinkedHashMap<>();
            attrs.put(ATTR_PROVIDER, provider);
            attrs.put(ATTR_OUTCOME, outcome);
            attrs.put(ATTR_DURATION, elapsed / 1_000_000.0);
            attrs.put(TOKENS_PROMPT, usage.promptTokens());
            attrs.put(TOKENS_COMPLETION, usage.completionTokens());
            attrs.put(TOKENS_TOTAL, usage.totalTokens());
            TelemetryPort.LogLevel level = SUCCESS.equals(outcome)
                    ? TelemetryPort.LogLevel.INFO : TelemetryPort.LogLevel.WARN;
            telemetry.logEvent(level, EVENT, attrs, Map.of());
            span.end();
        }
    }

    private static void setTokenAttributes(TelemetryPort.SpanHandle span, TokenUsage usage) {
        span.setAttribute(TOKENS_PROMPT, usage.promptTokens());
        span.setAttribute(TOKENS_COMPLETION, usage.completionTokens());
        span.setAttribute(TOKENS_TOTAL, usage.totalTokens());
    }
}
