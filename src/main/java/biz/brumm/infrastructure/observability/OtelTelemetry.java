package biz.brumm.infrastructure.observability;

import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.port.out.TelemetryPort;
import biz.brumm.domain.service.TelemetryRedactor;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.logs.Logger;
import io.opentelemetry.api.logs.Severity;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.trace.SdkTracerProvider;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * OpenTelemetry-Implementierung des {@link TelemetryPort}: Traces, Metriken und
 * strukturierte Logs mit Redaktion vor jedem Export.
 * <p>
 * Inhalte werden ausschliesslich bei aktivierter Content-Erfassung exportiert und
 * durchlaufen davor immer den {@link TelemetryRedactor}. Trace-, Log- und
 * Metrik-Attribute enthalten keine Session-Keys, Sender-IDs, Thread-IDs oder
 * ungepruefte Inhalte.
 */
public final class OtelTelemetry implements TelemetryPort {

    private static final String INSTRUMENTATION_SCOPE = "biz.brumm.observability";
    private static final String ATTR_OUTCOME = "outcome";
    private static final String ATTR_PROVIDER = "provider";
    private static final String ATTR_TOOL = "tool";
    private static final String ATTR_TYPE = "type";
    private static final String TOKEN_PROMPT = "prompt";
    private static final String TOKEN_COMPLETION = "completion";
    private static final String SPAN_AGENT_RUN = "agent.run";
    private static final String SPAN_MODEL_CALL = "model.call";
    private static final String SPAN_TOOL_CALL = "tool.call";
    private static final Set<String> CONTENT_KEYS = Set.of(
            TOKEN_PROMPT, TOKEN_COMPLETION, "content", "arguments", "result", "message");

    private final SdkTracerProvider tracerProvider;
    private final SdkMeterProvider meterProvider;
    private final SdkLoggerProvider loggerProvider;
    private final boolean contentCaptureEnabled;
    private final TelemetryRedactor redactor;
    private final Tracer tracer;
    private final Logger otelLogger;

    private final LongCounter agentRuns;
    private final DoubleHistogram agentDuration;
    private final LongCounter modelCalls;
    private final DoubleHistogram modelDuration;
    private final LongCounter modelTokens;
    private final LongCounter toolCalls;
    private final DoubleHistogram toolDuration;

    public OtelTelemetry(SdkTracerProvider tracerProvider, SdkMeterProvider meterProvider,
                         SdkLoggerProvider loggerProvider, boolean contentCaptureEnabled,
                         TelemetryRedactor redactor) {
        this.tracerProvider = tracerProvider;
        this.meterProvider = meterProvider;
        this.loggerProvider = loggerProvider;
        this.contentCaptureEnabled = contentCaptureEnabled;
        this.redactor = redactor == null
                ? new TelemetryRedactor(null, null) : redactor;
        this.tracer = tracerProvider.get(INSTRUMENTATION_SCOPE);
        this.otelLogger = loggerProvider.get(INSTRUMENTATION_SCOPE);
        Meter meter = meterProvider.get(INSTRUMENTATION_SCOPE);
        this.agentRuns = meter.counterBuilder("jclaw.agent.runs")
                .setDescription("Anzahl der Agent-Laeufe nach Ergebnis.")
                .build();
        this.agentDuration = meter.histogramBuilder("jclaw.agent.run.duration")
                .setUnit("ms")
                .setDescription("Dauer der Agent-Laeufe.")
                .build();
        this.modelCalls = meter.counterBuilder("jclaw.model.calls")
                .setDescription("Anzahl der Modellaufrufe nach Ergebnis.")
                .build();
        this.modelDuration = meter.histogramBuilder("jclaw.model.call.duration")
                .setUnit("ms")
                .setDescription("Dauer der Modellaufrufe.")
                .build();
        this.modelTokens = meter.counterBuilder("jclaw.model.tokens")
                .setDescription("Verbrauchte Modell-Tokens nach Typ.")
                .build();
        this.toolCalls = meter.counterBuilder("jclaw.tool.calls")
                .setDescription("Anzahl der Tool-Aufrufe nach Tool und Ergebnis.")
                .build();
        this.toolDuration = meter.histogramBuilder("jclaw.tool.call.duration")
                .setUnit("ms")
                .setDescription("Dauer der Tool-Aufrufe.")
                .build();
    }

    @Override
    public SpanHandle startAgentRun() {
        OtelSpanHandle handle = startSpan(SPAN_AGENT_RUN);
        handle.setAttribute("agent.name", "jclaw");
        return handle;
    }

    @Override
    public SpanHandle startModelCall(String provider) {
        OtelSpanHandle handle = startSpan(SPAN_MODEL_CALL);
        handle.setAttribute("model.provider", provider);
        return handle;
    }

    @Override
    public SpanHandle startToolCall(String toolName) {
        OtelSpanHandle handle = startSpan(SPAN_TOOL_CALL);
        handle.setAttribute("tool.name", toolName);
        return handle;
    }

    private OtelSpanHandle startSpan(String name) {
        Span span = tracer.spanBuilder(name)
                .setSpanKind(SpanKind.INTERNAL)
                .setParent(Context.current())
                .startSpan();
        return new OtelSpanHandle(span);
    }

    @Override
    public void recordAgentRun(String outcome, long durationNanos, int iterations, TokenUsage usage) {
        Attributes attrs = Attributes.of(
                AttributeKey.stringKey(ATTR_OUTCOME), safe(outcome));
        agentRuns.add(1, attrs);
        agentDuration.record(toMillis(durationNanos), attrs);
    }

    @Override
    public void recordModelCall(String provider, String outcome, long durationNanos, TokenUsage usage) {
        Attributes attrs = Attributes.builder()
                .put(AttributeKey.stringKey(ATTR_PROVIDER), safe(provider))
                .put(AttributeKey.stringKey(ATTR_OUTCOME), safe(outcome))
                .build();
        modelCalls.add(1, attrs);
        modelDuration.record(toMillis(durationNanos), attrs);
        if (usage != null) {
            recordTokens(TOKEN_PROMPT, usage.promptTokens());
            recordTokens(TOKEN_COMPLETION, usage.completionTokens());
        }
    }

    private void recordTokens(String type, long tokens) {
        if (tokens <= 0) {
            return;
        }
        modelTokens.add(tokens, Attributes.of(AttributeKey.stringKey(ATTR_TYPE), type));
    }

    @Override
    public void recordToolCall(String toolName, String outcome, long durationNanos) {
        Attributes attrs = Attributes.builder()
                .put(AttributeKey.stringKey(ATTR_TOOL), safe(toolName))
                .put(AttributeKey.stringKey(ATTR_OUTCOME), safe(outcome))
                .build();
        toolCalls.add(1, attrs);
        toolDuration.record(toMillis(durationNanos), attrs);
    }

    @Override
    public void logEvent(LogLevel level, String event, Map<String, Object> attributes,
                         Map<String, String> content) {
        if (event == null) {
            return;
        }
        AttributesBuilder attrs = Attributes.builder();
        String safeEvent = redactor.redact(event);
        attrs.put(AttributeKey.stringKey("event.name"), safeEvent);
        if (attributes != null) {
            attributes.forEach((key, value) -> {
                if (contentCaptureEnabled || !isSensitiveKey(key)) {
                    putAttribute(attrs, key, value);
                }
            });
        }
        if (contentCaptureEnabled && content != null) {
            content.forEach((key, value) -> {
                if (key != null && value != null) {
                    attrs.put(AttributeKey.stringKey(key), redactor.redact(value));
                }
            });
        }
        otelLogger.logRecordBuilder()
                .setEventName(safeEvent)
                .setSeverity(severity(level))
                .setBody(safeEvent)
                .setAllAttributes(attrs.build())
                .emit();
    }

    @Override
    public boolean contentCaptureEnabled() {
        return contentCaptureEnabled;
    }

    @Override
    public void close() {
        tracerProvider.close();
        meterProvider.close();
        loggerProvider.close();
    }

    private String safe(String value) {
        return value == null ? "" : redactor.redact(value);
    }

    /** Schuetzt Identitaets- und Inhaltsfelder bei deaktivierter Content-Erfassung. */
    static boolean isSensitiveKey(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        String normalized = key.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        if (normalized.contains("session") || normalized.contains("sender")
                || normalized.contains("thread") || normalized.contains("userid")) {
            return true;
        }
        return CONTENT_KEYS.stream().anyMatch(normalized::startsWith);
    }

    private static double toMillis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static Severity severity(LogLevel level) {
        if (level == null) {
            return Severity.INFO;
        }
        return switch (level) {
            case WARN -> Severity.WARN;
            case ERROR -> Severity.ERROR;
            case INFO -> Severity.INFO;
        };
    }

    private void putAttribute(AttributesBuilder builder, String key, Object value) {
        if (key == null || value == null) {
            return;
        }
        switch (value) {
            case String s -> builder.put(AttributeKey.stringKey(key), redactor.redact(s));
            case Integer i -> builder.put(AttributeKey.longKey(key), i.longValue());
            case Long l -> builder.put(AttributeKey.longKey(key), l);
            case Double d -> builder.put(AttributeKey.doubleKey(key), d);
            case Float f -> builder.put(AttributeKey.doubleKey(key), f.doubleValue());
            case Boolean b -> builder.put(AttributeKey.booleanKey(key), b);
            default -> builder.put(AttributeKey.stringKey(key), redactor.redact(String.valueOf(value)));
        }
    }

    private final class OtelSpanHandle implements SpanHandle {

        private final Span span;
        private final Scope scope;
        private final AtomicBoolean ended = new AtomicBoolean(false);

        private OtelSpanHandle(Span span) {
            this.span = span;
            this.scope = span.makeCurrent();
        }

        @Override
        public void setAttribute(String key, Object value) {
            if (ended.get() || key == null || value == null) {
                return;
            }
            if (!contentCaptureEnabled && isSensitiveKey(key)) {
                return;
            }
            switch (value) {
                case String s -> span.setAttribute(key, redactor.redact(s));
                case Integer i -> span.setAttribute(key, i.longValue());
                case Long l -> span.setAttribute(key, l);
                case Double d -> span.setAttribute(key, d);
                case Float f -> span.setAttribute(key, f.doubleValue());
                case Boolean b -> span.setAttribute(key, b);
                default -> span.setAttribute(key, redactor.redact(String.valueOf(value)));
            }
        }

        @Override
        public void setContent(String key, String value) {
            if (!contentCaptureEnabled || value == null) {
                return;
            }
            setAttribute(key, value);
        }

        @Override
        public void setError(Throwable error) {
            if (ended.get()) {
                return;
            }
            span.setStatus(StatusCode.ERROR);
            if (error != null) {
                span.setAttribute("error.type", error.getClass().getSimpleName());
            }
        }

        @Override
        public void end() {
            if (ended.compareAndSet(false, true)) {
                scope.close();
                span.end();
            }
        }
    }
}
