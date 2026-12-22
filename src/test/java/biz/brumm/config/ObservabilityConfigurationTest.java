package biz.brumm.config;

import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.port.out.TelemetryPort;
import biz.brumm.infrastructure.observability.OtelTelemetry;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.metrics.export.MetricReader;
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ObservabilityConfigurationTest {

    private static final String ATTR_OUTCOME = "outcome";
    private static final String ATTR_SESSION_ID = "sessionId";
    private static final String CONTENT_PROMPT = "content.prompt";
    private static final String SESSION_SECRET = "session-secret";
    private static final String PROMPT_CONTENT = "prompt-inhalt";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ObservabilityConfiguration.class);

    @Test
    void disabledDefaultRegistersNoopWithoutExporters() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(TelemetryPort.class);
            TelemetryPort telemetry = context.getBean(TelemetryPort.class);
            assertThat(telemetry).isInstanceOf(TelemetryPort.Noop.class);
            assertThat(telemetry.contentCaptureEnabled()).isFalse();

            telemetry.startAgentRun().end();
            telemetry.startModelCall("ollama").end();
            telemetry.startToolCall("lookup").end();
            telemetry.recordAgentRun("success", 1_000_000, 1, TokenUsage.NONE);
            telemetry.logEvent(TelemetryPort.LogLevel.INFO, "event", Map.of(), Map.of());
            telemetry.close();
        });
    }

    @Test
    void disabledIntegrationExportsNothingEvenIfExportersArePresent() {
        InMemorySpanExporter spans = InMemorySpanExporter.create();
        InMemoryMetricReader metrics = InMemoryMetricReader.create();
        InMemoryLogRecordExporter logs = InMemoryLogRecordExporter.create();
        runner.withBean(SpanExporter.class, () -> spans)
                .withBean(MetricReader.class, () -> metrics)
                .withBean(LogRecordExporter.class, () -> logs)
                .withPropertyValues("jclaw.observability.otel.enabled=false")
                .run(context -> {
                    TelemetryPort telemetry = context.getBean(TelemetryPort.class);
                    telemetry.startAgentRun().end();
                    telemetry.recordAgentRun("success", 1_000_000, 1, TokenUsage.NONE);
                    telemetry.logEvent(TelemetryPort.LogLevel.INFO, "event", Map.of(), Map.of());

                    assertThat(spans.getFinishedSpanItems()).isEmpty();
                    assertThat(metrics.collectAllMetrics()).isEmpty();
                    assertThat(logs.getFinishedLogRecordItems()).isEmpty();
                });
    }

    @Test
    void enabledIntegrationUsesInMemoryExportersAndFiltersSensitiveData() {
        InMemorySpanExporter spans = InMemorySpanExporter.create();
        InMemoryMetricReader metrics = InMemoryMetricReader.create();
        InMemoryLogRecordExporter logs = InMemoryLogRecordExporter.create();
        runner.withBean(SpanExporter.class, () -> spans)
                .withBean(MetricReader.class, () -> metrics)
                .withBean(LogRecordExporter.class, () -> logs)
                .withPropertyValues(
                        "jclaw.observability.otel.enabled=true",
                        "jclaw.observability.otel.service-name=test-service",
                        "jclaw.observability.otel.sample-rate=1.0",
                        "jclaw.observability.content-capture.enabled=false")
                .run(context -> {
                    assertThat(context.getBean(TelemetryPort.class)).isInstanceOf(OtelTelemetry.class);
                    TelemetryPort telemetry = context.getBean(TelemetryPort.class);

                    TelemetryPort.SpanHandle span = telemetry.startAgentRun();
                    span.setAttribute(ATTR_SESSION_ID, SESSION_SECRET);
                    span.setAttribute(CONTENT_PROMPT, PROMPT_CONTENT);
                    span.setAttribute(ATTR_OUTCOME, "success");
                    span.end();
                    telemetry.recordAgentRun("success", 1_000_000, 1, TokenUsage.NONE);
                    telemetry.logEvent(TelemetryPort.LogLevel.INFO, "agent.run",
                            Map.of(ATTR_SESSION_ID, SESSION_SECRET, ATTR_OUTCOME, "success"),
                            Map.of(CONTENT_PROMPT, PROMPT_CONTENT));

                    List<SpanData> finished = spans.getFinishedSpanItems();
                    assertThat(finished).singleElement().satisfies(item -> {
                        assertThat(item.getResource().getAttribute(
                                io.opentelemetry.api.common.AttributeKey.stringKey("service.name")))
                                .isEqualTo("test-service");
                        assertThat(item.getAttributes().asMap().keySet())
                                .noneMatch(key -> key.getKey().equalsIgnoreCase(ATTR_SESSION_ID))
                                .noneMatch(key -> key.getKey().startsWith("content"));
                    });
                    List<LogRecordData> logRecords = logs.getFinishedLogRecordItems();
                    assertThat(logRecords).singleElement().satisfies(record -> {
                        assertThat(record.getAttributes().asMap().keySet())
                                .noneMatch(key -> key.getKey().equalsIgnoreCase(ATTR_SESSION_ID))
                                .noneMatch(key -> key.getKey().startsWith("content"));
                    });
                    Collection<MetricData> collected = metrics.collectAllMetrics();
                    assertThat(collected).extracting(MetricData::getName)
                            .contains("jclaw.agent.runs", "jclaw.agent.run.duration");
                });
    }

    @Test
    void invalidRedactionPatternFailsApplicationStartup() {
        runner.withPropertyValues("jclaw.observability.redaction.patterns=bad[")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .hasStackTraceContaining("Ungueltiges Redaktionsmuster");
                });
    }
}
