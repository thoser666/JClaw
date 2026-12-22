package biz.brumm.infrastructure.observability;

import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.ObservabilityProperties;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.port.out.TelemetryPort;
import biz.brumm.domain.service.CredentialLeakGuard;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.logs.Severity;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.metrics.data.HistogramPointData;
import io.opentelemetry.sdk.metrics.data.LongPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OtelTelemetryTest {

    private static final String SECRET = "MEIN-TOPSECRET-123";
    private static final String REDACTED = CredentialLeakGuard.REDACTED;
    private static final String ENDPOINT = "http://localhost:4318";
    private static final String PROVIDER = "ollama";
    private static final String TOOL = "lookup_probe";
    private static final String SUCCESS = "success";
    private static final String ERROR = "error";
    private static final String BUDGET = "budget";
    private static final String BLOCKED = "blocked";
    private static final String AGENT_RUNS = "jclaw.agent.runs";
    private static final String MODEL_CALLS = "jclaw.model.calls";
    private static final String MODEL_TOKENS = "jclaw.model.tokens";
    private static final String TOOL_CALLS = "jclaw.tool.calls";
    private static final String ARGUMENTS_KEY = "content.tool.arguments";
    private static final String ATTR_OUTCOME = "outcome";
    private static final String ATTR_TYPE = "type";
    private static final String CONTENT_PROMPT = "content.prompt";
    private static final String CONTENT_NOTE = "content.note";
    private static final String EVENT_AGENT_RUN = "agent.run";
    private static final String PROMPT = "prompt";
    private static final String COMPLETION = "completion";

    private static final class Fixture implements AutoCloseable {

        private final OtelTelemetry telemetry;
        private final InMemorySpanExporter spans;
        private final InMemoryMetricReader metrics;
        private final InMemoryLogRecordExporter logs;

        private Fixture(OtelTelemetry telemetry, InMemorySpanExporter spans,
                        InMemoryMetricReader metrics, InMemoryLogRecordExporter logs) {
            this.telemetry = telemetry;
            this.spans = spans;
            this.metrics = metrics;
            this.logs = logs;
        }

        @Override
        public void close() {
            telemetry.close();
        }
    }

    private static Fixture fixture(boolean capture, List<String> patterns) {
        ObservabilityProperties properties = new ObservabilityProperties(
                new ObservabilityProperties.Otel(true, ENDPOINT, 1.0, "jclaw-test"),
                new ObservabilityProperties.ContentCapture(capture),
                new ObservabilityProperties.Redaction(patterns));
        CredentialLeakGuard guard = new CredentialLeakGuard(
                new GuardrailProperties(false, List.of(SECRET), List.of()), null);
        InMemorySpanExporter spans = InMemorySpanExporter.create();
        InMemoryMetricReader metrics = InMemoryMetricReader.create();
        InMemoryLogRecordExporter logs = InMemoryLogRecordExporter.create();
        OtelTelemetry telemetry = OtelTelemetryFactory.create(properties, guard, spans, metrics, logs);
        return new Fixture(telemetry, spans, metrics, logs);
    }

    @Test
    void spansFormHierarchyAndRedactAttributes() {
        try (Fixture fixture = fixture(false, List.of("custom-[0-9]+"))) {
            TelemetryPort.SpanHandle agent = fixture.telemetry.startAgentRun();
            agent.setAttribute("note", "Wert " + SECRET + " und custom-123");
            agent.setContent(CONTENT_PROMPT, "geheimer Prompt");
            TelemetryPort.SpanHandle model = fixture.telemetry.startModelCall(PROVIDER);
            model.setAttribute("iteration", 1);
            model.end();
            TelemetryPort.SpanHandle tool = fixture.telemetry.startToolCall(TOOL);
            tool.setContent(ARGUMENTS_KEY, "geheime Argumente");
            tool.end();
            agent.end();

            List<SpanData> spans = fixture.spans.getFinishedSpanItems();
            SpanData agentData = span(spans, EVENT_AGENT_RUN);
            SpanData modelData = span(spans, "model.call");
            SpanData toolData = span(spans, "tool.call");

            assertThat(modelData.getParentSpanId()).isEqualTo(agentData.getSpanId());
            assertThat(toolData.getParentSpanId()).isEqualTo(agentData.getSpanId());
            assertThat(agentData.getAttributes().get(AttributeKey.stringKey("note")))
                    .isEqualTo("Wert " + REDACTED + " und " + REDACTED);
            assertThat(agentData.getAttributes().asMap().keySet())
                    .noneMatch(key -> key.getKey().startsWith("content"));
            assertNoSecret(agentData);
            assertNoSecret(modelData);
            assertNoSecret(toolData);
        }
    }

    @Test
    void contentCaptureEnabledExportsOnlyRedactedContent() {
        try (Fixture fixture = fixture(true, List.of("custom-[0-9]+"))) {
            TelemetryPort.SpanHandle agent = fixture.telemetry.startAgentRun();
            agent.setContent(CONTENT_PROMPT, "Prompt " + SECRET + " custom-123");
            agent.setAttribute(CONTENT_NOTE, "direkt " + SECRET);
            agent.end();
            fixture.telemetry.logEvent(TelemetryPort.LogLevel.INFO, EVENT_AGENT_RUN,
                    Map.of(ATTR_OUTCOME, SUCCESS),
                    Map.of(CONTENT_PROMPT, "Log " + SECRET + " custom-123"));

            SpanData agentData = span(fixture.spans.getFinishedSpanItems(), EVENT_AGENT_RUN);
            assertThat(agentData.getAttributes().get(AttributeKey.stringKey(CONTENT_PROMPT)))
                    .isEqualTo("Prompt " + REDACTED + " " + REDACTED);
            assertThat(agentData.getAttributes().get(AttributeKey.stringKey(CONTENT_NOTE)))
                    .isEqualTo("direkt " + REDACTED);
            assertNoSecret(agentData);

            LogRecordData log = fixture.logs.getFinishedLogRecordItems().get(0);
            assertThat(log.getEventName()).isEqualTo(EVENT_AGENT_RUN);
            assertThat(log.getBody().asString()).isEqualTo(EVENT_AGENT_RUN);
            assertThat(log.getSeverity()).isEqualTo(Severity.INFO);
            assertThat(log.getAttributes().get(AttributeKey.stringKey(CONTENT_PROMPT)))
                    .isEqualTo("Log " + REDACTED + " " + REDACTED);
            assertNoSecret(log.getAttributes().asMap().values().toString());
        }
    }

    @Test
    void contentCaptureDisabledFiltersSensitiveAttributesAndContent() {
        try (Fixture fixture = fixture(false, List.of())) {
            TelemetryPort.SpanHandle span = fixture.telemetry.startAgentRun();
            span.setAttribute("sessionId", "session-1");
            span.setAttribute("sessionKey", "session-key");
            span.setAttribute("sender.id", "sender-1");
            span.setAttribute("thread_id", "thread-1");
            span.setAttribute("userId", "user-1");
            span.setAttribute(PROMPT, "prompt-inhalt");
            span.setAttribute(CONTENT_PROMPT, "content-inhalt");
            span.setAttribute("message", "nachricht");
            span.setAttribute(ATTR_OUTCOME, SUCCESS);
            span.setAttribute("iteration", 2L);
            span.setAttribute("ratio", 0.5);
            span.setAttribute("flag", true);
            span.setAttribute("object", new Object());
            span.end();

            FixtureLog log = logSensitiveAttributes(fixture);

            SpanData data = span(fixture.spans.getFinishedSpanItems(), EVENT_AGENT_RUN);
            assertThat(data.getAttributes().asMap().keySet())
                    .extracting(AttributeKey::getKey)
                    .contains(ATTR_OUTCOME, "iteration", "ratio", "flag")
                    .doesNotContain("sessionId", "sessionKey", "sender.id", "thread_id", "userId",
                            PROMPT, CONTENT_PROMPT, "message");
            assertThat(log.attributes().keySet())
                    .contains(ATTR_OUTCOME, "iterations")
                    .doesNotContain("sessionId", "senderId", "threadId", "userId", CONTENT_PROMPT,
                            PROMPT, "message");
        }
    }

    private record FixtureLog(Map<String, Object> attributes) {
    }

    private static FixtureLog logSensitiveAttributes(Fixture fixture) {
        TelemetryPort telemetry = fixture.telemetry;
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("sessionId", "session-1");
        attrs.put("sessionKey", "session-key");
        attrs.put("senderId", "sender-1");
        attrs.put("threadId", "thread-1");
        attrs.put("userId", "user-1");
        attrs.put(PROMPT, "prompt-inhalt");
        attrs.put("content", "content-inhalt");
        attrs.put("message", "nachricht");
        attrs.put(ATTR_OUTCOME, SUCCESS);
        attrs.put("iterations", 2);
        attrs.put("duration", 1.5);
        attrs.put("longValue", 7L);
        attrs.put("floatValue", 1.5f);
        attrs.put("flag", true);
        attrs.put("custom", new Object());
        telemetry.logEvent(TelemetryPort.LogLevel.INFO, EVENT_AGENT_RUN,
                attrs, Map.of(CONTENT_PROMPT, "nicht exportieren"));
        telemetry.logEvent(null, "ignored", Map.of(), Map.of());

        LogRecordData record = fixture.logs.getFinishedLogRecordItems().get(0);
        Map<String, Object> safe = new LinkedHashMap<>();
        record.getAttributes().forEach((key, value) -> safe.put(key.getKey(), value));
        return new FixtureLog(safe);
    }

    @Test
    void errorsAreMarkedOnSpansAndExceptionMessageIsNotExported() {
        try (Fixture fixture = fixture(false, List.of())) {
            TelemetryPort.SpanHandle agent = fixture.telemetry.startAgentRun();
            TelemetryPort.SpanHandle model = fixture.telemetry.startModelCall(PROVIDER);
            RuntimeException error = new RuntimeException("Fehler mit " + SECRET);
            model.setError(error);
            model.end();
            agent.setError(error);
            agent.end();
            agent.end();
            agent.setAttribute("late", "ignored");
            agent.setError(error);

            SpanData agentData = span(fixture.spans.getFinishedSpanItems(), EVENT_AGENT_RUN);
            SpanData modelData = span(fixture.spans.getFinishedSpanItems(), "model.call");
            assertThat(agentData.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
            assertThat(modelData.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
            assertThat(agentData.getAttributes().get(AttributeKey.stringKey("error.type")))
                    .isEqualTo("RuntimeException");
            assertThat(agentData.getAttributes().asMap().keySet())
                    .noneMatch(key -> key.getKey().equals("late"));
            assertThat(agentData.getEvents()).isEmpty();
            assertNoSecret(agentData);
            assertNoSecret(modelData);
            assertThat(modelData.getAttributes().asMap().values().toString()).doesNotContain("Fehler mit");
        }
    }

    @Test
    void recordsMetricsWithBoundedLabelsAndTokens() {
        try (Fixture fixture = fixture(false, List.of())) {
            TelemetryPort telemetry = fixture.telemetry;
            telemetry.recordAgentRun(SUCCESS, 5_000_000, 2, new TokenUsage(10, 5));
            telemetry.recordAgentRun(BLOCKED, 1_000_000, 0, TokenUsage.NONE);
            telemetry.recordAgentRun(ERROR, 2_000_000, 1, TokenUsage.NONE);
            telemetry.recordAgentRun(BUDGET, 3_000_000, 1, TokenUsage.NONE);
            telemetry.recordModelCall(PROVIDER, SUCCESS, 4_000_000, new TokenUsage(100, 20));
            telemetry.recordModelCall(PROVIDER, ERROR, 1_000_000, TokenUsage.NONE);
            telemetry.recordToolCall(TOOL, SUCCESS, 2_000_000);
            telemetry.recordToolCall(TOOL, ERROR, 1_000_000);

            Collection<MetricData> metrics = fixture.metrics.collectAllMetrics();
            MetricData agentRuns = metric(metrics, AGENT_RUNS);
            assertThat(agentRuns.getLongSumData().getPoints())
                    .extracting(point -> point.getAttributes().get(AttributeKey.stringKey(ATTR_OUTCOME)))
                    .containsExactlyInAnyOrder(SUCCESS, BLOCKED, ERROR, BUDGET);
            assertThat(metric(metrics, MODEL_CALLS).getLongSumData().getPoints())
                    .hasSize(2);
            Map<String, Long> tokens = longPoints(metric(metrics, MODEL_TOKENS), ATTR_TYPE);
            assertThat(tokens).containsEntry(PROMPT, 100L).containsEntry(COMPLETION, 20L);
            assertThat(longPoints(metric(metrics, TOOL_CALLS), ATTR_OUTCOME))
                    .containsEntry(SUCCESS, 1L).containsEntry(ERROR, 1L);
            assertThat(metric(metrics, "jclaw.agent.run.duration").getHistogramData().getPoints())
                    .hasSize(4);
            assertThat(histogramSum(metric(metrics, "jclaw.model.call.duration"))).isEqualTo(5.0);
            assertThat(histogramSum(metric(metrics, "jclaw.tool.call.duration"))).isEqualTo(3.0);

            for (MetricData metricData : metrics) {
                if (metricData.getName().endsWith(".duration")) {
                    assertThat(metricData.getUnit()).isEqualTo("ms");
                } else {
                    assertThat(metricData.getUnit()).isEmpty();
                }
                assertNoSecret(metricData.getDescription() == null ? "" : metricData.getDescription());
            }
            assertThat(metrics).allSatisfy(metricData -> assertNoSecret(metricData.getName()));
        }
    }

    @Test
    void logLevelsAndRedactionWork() {
        try (Fixture fixture = fixture(false, List.of())) {
            TelemetryPort telemetry = fixture.telemetry;
            telemetry.logEvent(TelemetryPort.LogLevel.WARN, "warn " + SECRET, Map.of(), Map.of());
            telemetry.logEvent(TelemetryPort.LogLevel.ERROR, "error", null, null);
            telemetry.logEvent(null, "info", null, null);

            List<LogRecordData> records = fixture.logs.getFinishedLogRecordItems();
            assertThat(records).hasSize(3);
            assertThat(records.get(0).getSeverity()).isEqualTo(Severity.WARN);
            assertThat(records.get(0).getBody().asString()).isEqualTo("warn " + REDACTED);
            assertThat(records.get(1).getSeverity()).isEqualTo(Severity.ERROR);
            assertThat(records.get(2).getSeverity()).isEqualTo(Severity.INFO);
            assertNoSecret(records.toString());
        }
    }

    @Test
    void sensitiveKeyClassificationIsCaseAndFormatIndependent() {
        assertThat(OtelTelemetry.isSensitiveKey("Session_ID")).isTrue();
        assertThat(OtelTelemetry.isSensitiveKey("sender.id")).isTrue();
        assertThat(OtelTelemetry.isSensitiveKey("Thread-ID")).isTrue();
        assertThat(OtelTelemetry.isSensitiveKey("userId")).isTrue();
        assertThat(OtelTelemetry.isSensitiveKey("content.tool.result")).isTrue();
        assertThat(OtelTelemetry.isSensitiveKey(PROMPT)).isTrue();
        assertThat(OtelTelemetry.isSensitiveKey("outcome")).isFalse();
        assertThat(OtelTelemetry.isSensitiveKey(null)).isFalse();
        assertThat(OtelTelemetry.isSensitiveKey(" ")).isFalse();
    }

    private static SpanData span(List<SpanData> spans, String name) {
        return spans.stream().filter(span -> span.getName().equals(name)).findFirst().orElseThrow();
    }

    private static MetricData metric(Collection<MetricData> metrics, String name) {
        return metrics.stream().filter(metric -> metric.getName().equals(name)).findFirst().orElseThrow();
    }

    private static Map<String, Long> longPoints(MetricData metric, String label) {
        Map<String, Long> values = new LinkedHashMap<>();
        for (LongPointData point : metric.getLongSumData().getPoints()) {
            values.put(point.getAttributes().get(AttributeKey.stringKey(label)), point.getValue());
        }
        return values;
    }

    private static double histogramSum(MetricData metric) {
        return metric.getHistogramData().getPoints().stream()
                .mapToDouble(HistogramPointData::getSum)
                .sum();
    }

    private static void assertNoSecret(SpanData span) {
        assertNoSecret(span.getAttributes().asMap().toString());
    }

    private static void assertNoSecret(String text) {
        assertThat(text).doesNotContain(SECRET).doesNotContain("custom-123")
                .doesNotContain("geheimer Prompt").doesNotContain("geheime Argumente");
    }
}
