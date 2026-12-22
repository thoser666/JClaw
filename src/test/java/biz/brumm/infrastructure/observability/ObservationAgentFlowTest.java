package biz.brumm.infrastructure.observability;

import biz.brumm.config.AiRetryProperties;
import biz.brumm.config.ClawAgentProperties;
import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.ObservabilityProperties;
import biz.brumm.config.RunBudgetProperties;
import biz.brumm.config.SkillProperties;
import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.model.RunBudgetKind;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.HookCallback;
import biz.brumm.domain.port.out.PluginHookDispatcher;
import biz.brumm.domain.port.out.SkillProvider;
import biz.brumm.domain.port.out.TelemetryPort;
import biz.brumm.domain.service.ClawAgentService;
import biz.brumm.domain.service.CompactionService;
import biz.brumm.domain.service.CredentialLeakGuard;
import biz.brumm.domain.service.GoalService;
import biz.brumm.domain.service.MemoryVaultService;
import biz.brumm.domain.service.RunBudgetExceededException;
import biz.brumm.domain.service.SessionService;
import biz.brumm.infrastructure.adapter.out.ai.ModelCallRetry;
import biz.brumm.infrastructure.adapter.out.ai.OllamaAiAdapter;
import biz.brumm.infrastructure.adapter.out.plugin.NodeSidecarPluginRuntime;
import biz.brumm.infrastructure.mcp.McpToolRegistry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.logs.Severity;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.metrics.data.LongPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ObservationAgentFlowTest {

    private static final String SECRET = "MEIN-TOPSECRET-123";
    private static final String REDACTED = CredentialLeakGuard.REDACTED;
    private static final String ENDPOINT = "http://localhost:4318";
    private static final String PROVIDER = "ollama";
    private static final String TOOL_NAME = "lookup_probe";
    private static final String SUCCESS = "success";
    private static final String ERROR = "error";
    private static final String BUDGET = "budget";
    private static final String AGENT_RUN = "agent.run";
    private static final String MODEL_CALL = "model.call";
    private static final String TOOL_CALL = "tool.call";
    private static final String CONTENT_PROMPT = "content.prompt";
    private static final String CONTENT_COMPLETION = "content.completion";
    private static final String ATTR_OUTCOME = "outcome";
    private static final String PROMPT_PREFIX = "Prompt ";
    private static final String CUSTOM_PATTERN = "custom-[0-9]+";
    private static final String CUSTOM_VALUE = "custom-123";
    private static final String FINAL_ANSWER = "Fertig";
    private static final String AGENT_RUNS_METRIC = "jclaw.agent.runs";
    private static final String MODEL_CALLS_METRIC = "jclaw.model.calls";
    private static final String TOOL_CALLS_METRIC = "jclaw.tool.calls";
    private static final String MODEL_TOKENS_METRIC = "jclaw.model.tokens";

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
    void agentRunCreatesTraceWithModelAndToolSpansWithoutContentByDefault() {
        Fixture fixture = fixture(false, List.of());
        try (fixture) {
            LookupProbeTool tool = new LookupProbeTool();
            ChatModel chatModel = toolCallingChatModel(SECRET, FINAL_ANSWER + " " + SECRET);
            OllamaAiAdapter adapter = adapter(chatModel, List.of(tool), fixture.telemetry);
            ClawAgentService service = service(adapter, fixture.telemetry);

            AgentResponse response = service.handle(new AgentCommand(PROMPT_PREFIX + SECRET, null));

            assertThat(response.content()).isEqualTo(FINAL_ANSWER + " " + SECRET);
            assertThat(tool.calls).hasValue(1);
            List<SpanData> spans = fixture.spans.getFinishedSpanItems();
            SpanData agent = span(spans, AGENT_RUN);
            List<SpanData> modelSpans = spans.stream()
                    .filter(span -> span.getName().equals(MODEL_CALL)).toList();
            SpanData toolSpan = span(spans, TOOL_CALL);

            assertThat(agent.getParentSpanContext().isValid()).isFalse();
            assertThat(modelSpans).hasSize(2);
            assertThat(agent.getAttributes().get(AttributeKey.stringKey(ATTR_OUTCOME))).isEqualTo(SUCCESS);
            assertThat(agent.getAttributes().get(AttributeKey.longKey("iterations"))).isEqualTo(2L);
            assertThat(agent.getAttributes().get(AttributeKey.longKey("tokens.prompt"))).isEqualTo(100L);
            assertThat(agent.getAttributes().get(AttributeKey.longKey("tokens.completion"))).isEqualTo(20L);
            assertThat(modelSpans).allSatisfy(span ->
                    assertThat(span.getParentSpanId()).isEqualTo(agent.getSpanId()));
            assertThat(toolSpan.getParentSpanId()).isEqualTo(agent.getSpanId());
            assertThat(toolSpan.getAttributes().get(AttributeKey.stringKey("tool.name"))).isEqualTo(TOOL_NAME);

            for (SpanData span : spans) {
                assertNoContent(span);
                assertNoSecret(span.getAttributes().asMap().toString());
            }

            List<LogRecordData> logs = fixture.logs.getFinishedLogRecordItems();
            assertThat(logs).extracting(LogRecordData::getEventName)
                    .contains(AGENT_RUN, MODEL_CALL, TOOL_CALL);
            for (LogRecordData log : logs) {
                assertThat(log.getAttributes().asMap().keySet())
                        .extracting(AttributeKey::getKey)
                        .noneMatch(key -> key.startsWith("content"))
                        .noneMatch(key -> key.toLowerCase().contains("session"))
                        .noneMatch(key -> key.toLowerCase().contains("sender"))
                        .noneMatch(key -> key.toLowerCase().contains("thread"));
                assertNoSecret(log.getBody().asString());
                assertNoSecret(log.getAttributes().asMap().toString());
            }

            Collection<MetricData> metrics = fixture.metrics.collectAllMetrics();
            assertThat(longPoints(metric(metrics, AGENT_RUNS_METRIC), ATTR_OUTCOME))
                    .containsEntry(SUCCESS, 1L);
            assertThat(longPoints(metric(metrics, MODEL_CALLS_METRIC), ATTR_OUTCOME))
                    .containsEntry(SUCCESS, 2L);
            assertThat(longPoints(metric(metrics, MODEL_TOKENS_METRIC), "type"))
                    .containsEntry("prompt", 100L).containsEntry("completion", 20L);
            assertThat(longPoints(metric(metrics, TOOL_CALLS_METRIC), ATTR_OUTCOME))
                    .containsEntry(SUCCESS, 1L);
            assertMetricsHaveNoSensitiveLabels(metrics);
        }
    }

    @Test
    void contentCaptureEnabledExportsRedactedPromptCompletionAndToolContent() {
        Fixture fixture = fixture(true, List.of(CUSTOM_PATTERN));
        try (fixture) {
            LookupProbeTool tool = new LookupProbeTool();
            ChatModel chatModel = toolCallingChatModel(SECRET + " " + CUSTOM_VALUE,
                    FINAL_ANSWER + " " + SECRET + " " + CUSTOM_VALUE);
            OllamaAiAdapter adapter = adapter(chatModel, List.of(tool), fixture.telemetry);
            ClawAgentService service = service(adapter, fixture.telemetry);

            service.handle(new AgentCommand(PROMPT_PREFIX + SECRET + " " + CUSTOM_VALUE, null));

            List<SpanData> spans = fixture.spans.getFinishedSpanItems();
            SpanData agent = span(spans, AGENT_RUN);
            SpanData toolSpan = span(spans, TOOL_CALL);
            String prompt = agent.getAttributes().get(AttributeKey.stringKey(CONTENT_PROMPT));
            String completion = agent.getAttributes().get(AttributeKey.stringKey(CONTENT_COMPLETION));
            assertThat(prompt).contains(REDACTED).doesNotContain(SECRET).doesNotContain(CUSTOM_VALUE);
            assertThat(completion).contains(REDACTED).doesNotContain(SECRET).doesNotContain(CUSTOM_VALUE);
            assertThat(toolSpan.getAttributes().get(AttributeKey.stringKey("content.tool.arguments")))
                    .contains(REDACTED).doesNotContain(SECRET).doesNotContain(CUSTOM_VALUE);
            assertThat(toolSpan.getAttributes().get(AttributeKey.stringKey("content.tool.result")))
                    .contains(REDACTED).doesNotContain(SECRET).doesNotContain(CUSTOM_VALUE);

            List<LogRecordData> logs = fixture.logs.getFinishedLogRecordItems();
            LogRecordData agentLog = logs.stream()
                    .filter(log -> AGENT_RUN.equals(log.getEventName())).findFirst().orElseThrow();
            assertThat(agentLog.getAttributes().get(AttributeKey.stringKey(CONTENT_PROMPT)))
                    .contains(REDACTED).doesNotContain(SECRET);
            assertThat(agentLog.getAttributes().get(AttributeKey.stringKey(CONTENT_COMPLETION)))
                    .contains(REDACTED).doesNotContain(SECRET);
            for (LogRecordData log : logs) {
                assertThat(log.getAttributes().asMap().toString())
                        .doesNotContain(SECRET).doesNotContain(CUSTOM_VALUE);
            }
        }
    }

    @Test
    void failingAgentRunMarksSpansAsErrorAndCountsErrorMetric() {
        Fixture fixture = fixture(false, List.of());
        try (fixture) {
            ChatModel chatModel = mock(ChatModel.class);
            when(chatModel.getOptions()).thenReturn(OllamaChatOptions.builder().model("test-model").build());
            when(chatModel.call(any(Prompt.class)))
                    .thenThrow(new RuntimeException("Providerfehler " + SECRET));
            OllamaAiAdapter adapter = adapter(chatModel, List.of(), fixture.telemetry);
            ClawAgentService service = service(adapter, fixture.telemetry);

            AgentCommand command = new AgentCommand(PROMPT_PREFIX + SECRET, null);
            assertThatThrownBy(() -> service.handle(command))
                    .isInstanceOf(RuntimeException.class);

            List<SpanData> spans = fixture.spans.getFinishedSpanItems();
            SpanData agent = span(spans, AGENT_RUN);
            SpanData model = span(spans, MODEL_CALL);
            assertThat(agent.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
            assertThat(model.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
            assertThat(agent.getAttributes().get(AttributeKey.stringKey(ATTR_OUTCOME))).isEqualTo(ERROR);
            for (SpanData span : spans) {
                assertNoContent(span);
                assertNoSecret(span.getAttributes().asMap().toString());
            }
            for (LogRecordData log : fixture.logs.getFinishedLogRecordItems()) {
                assertNoSecret(log.getAttributes().asMap().toString());
                assertNoSecret(log.getBody().asString());
            }
            Collection<MetricData> metrics = fixture.metrics.collectAllMetrics();
            assertThat(longPoints(metric(metrics, AGENT_RUNS_METRIC), ATTR_OUTCOME))
                    .containsEntry(ERROR, 1L);
            assertThat(longPoints(metric(metrics, MODEL_CALLS_METRIC), ATTR_OUTCOME))
                    .containsEntry(ERROR, 1L);
        }
    }

    @Test
    void budgetAbortIsMarkedAsBudgetOutcome() {
        Fixture fixture = fixture(false, List.of());
        try (fixture) {
            AiProviderPort provider = mock(AiProviderPort.class);
            when(provider.execute(any(), any(), anyInt()))
                    .thenThrow(new RunBudgetExceededException(RunBudgetKind.TOKENS, 100, 120));
            ClawAgentService service = service(provider, fixture.telemetry);

            AgentCommand command = new AgentCommand(PROMPT_PREFIX + SECRET, null);
            assertThatThrownBy(() -> service.handle(command))
                    .isInstanceOf(RunBudgetExceededException.class);

            SpanData agent = span(fixture.spans.getFinishedSpanItems(), AGENT_RUN);
            assertThat(agent.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
            assertThat(agent.getAttributes().get(AttributeKey.stringKey(ATTR_OUTCOME))).isEqualTo(BUDGET);
            assertNoContent(agent);
            assertNoSecret(agent.getAttributes().asMap().toString());
            Collection<MetricData> metrics = fixture.metrics.collectAllMetrics();
            assertThat(longPoints(metric(metrics, AGENT_RUNS_METRIC), ATTR_OUTCOME))
                    .containsEntry(BUDGET, 1L);
            assertThat(fixture.logs.getFinishedLogRecordItems())
                    .anySatisfy(log -> {
                        assertThat(log.getEventName()).isEqualTo(AGENT_RUN);
                        assertThat(log.getSeverity()).isEqualTo(Severity.WARN);
                    });
        }
    }

    private static ChatModel toolCallingChatModel(String toolQuery, String finalAnswer) {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.getOptions()).thenReturn(OllamaChatOptions.builder().model("test-model").build());
        AssistantMessage toolCall = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("call_1", "function", TOOL_NAME,
                        "{\"query\":\"" + toolQuery + "\"}")))
                .build();
        ChatResponse toolResponse = new ChatResponse(List.of(new Generation(toolCall)));
        ChatResponse finalResponse = new ChatResponse(
                List.of(new Generation(AssistantMessage.builder().content(finalAnswer).build())),
                ChatResponseMetadata.builder().usage(new DefaultUsage(100, 20)).build());
        when(chatModel.call(any(Prompt.class))).thenReturn(toolResponse).thenReturn(finalResponse);
        return chatModel;
    }

    @SuppressWarnings("unchecked")
    private static OllamaAiAdapter adapter(ChatModel chatModel, List<AgentTool> tools, TelemetryPort telemetry) {
        ObjectProvider<McpToolRegistry> mcpProvider = mock(ObjectProvider.class);
        when(mcpProvider.getIfAvailable()).thenReturn(null);
        ObjectProvider<HookCallback> hookProvider = mock(ObjectProvider.class);
        when(hookProvider.getIfAvailable()).thenReturn(null);
        ObjectProvider<CompactionService> compactionProvider = mock(ObjectProvider.class);
        when(compactionProvider.getIfAvailable()).thenReturn(null);
        ObjectProvider<MemoryVaultService> vaultProvider = mock(ObjectProvider.class);
        when(vaultProvider.getIfAvailable()).thenReturn(null);
        ObjectProvider<NodeSidecarPluginRuntime> nodeProvider = mock(ObjectProvider.class);
        when(nodeProvider.getIfAvailable()).thenReturn(null);
        ToolCallingManager manager = DefaultToolCallingManager.builder().build();
        ModelCallRetry retry = new ModelCallRetry(new AiRetryProperties(1, Duration.ZERO));
        return new OllamaAiAdapter(chatModel, manager, tools, mcpProvider, newMemory(), name -> true,
                hookProvider, compactionProvider, vaultProvider, nodeProvider, retry, null, null,
                RunBudgetProperties.defaults(), telemetry);
    }

    private static ClawAgentService service(AiProviderPort provider, TelemetryPort telemetry) {
        SkillProvider skillProvider = mock(SkillProvider.class);
        when(skillProvider.findAll()).thenReturn(List.of());
        return new ClawAgentService(provider, new ClawAgentProperties(8, 10),
                new SkillProperties("./skills", List.of()), skillProvider,
                mock(SessionService.class), PluginHookDispatcher.noop(), mock(GoalService.class),
                null, RunBudgetProperties.defaults(), telemetry);
    }

    @SuppressWarnings({"deprecation", "java:S1874"})
    private static ChatMemory newMemory() {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(20)
                .build();
    }

    private static SpanData span(List<SpanData> spans, String name) {
        List<SpanData> matching = spans.stream().filter(span -> span.getName().equals(name)).toList();
        assertThat(matching).hasSize(1);
        return matching.get(0);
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

    private static void assertMetricsHaveNoSensitiveLabels(Collection<MetricData> metrics) {
        List<Object> points = new ArrayList<>();
        for (MetricData metric : metrics) {
            switch (metric.getType()) {
                case LONG_SUM -> points.addAll(metric.getLongSumData().getPoints());
                case HISTOGRAM -> points.addAll(metric.getHistogramData().getPoints());
                default -> pointTypeNotExpected(metric);
            }
        }
        for (Object point : points) {
            String text = point.toString();
            assertNoSecret(text);
            assertThat(text).doesNotContain("session").doesNotContain("sender").doesNotContain("thread");
        }
    }

    private static void pointTypeNotExpected(MetricData metric) {
        throw new AssertionError("Unerwarteter Metriktyp: " + metric.getType());
    }

    private static void assertNoContent(SpanData span) {
        assertThat(span.getAttributes().asMap().keySet())
                .extracting(AttributeKey::getKey)
                .noneMatch(key -> key.startsWith("content"));
    }

    private static void assertNoSecret(String text) {
        assertThat(text).doesNotContain(SECRET).doesNotContain(CUSTOM_VALUE);
    }

    static final class LookupProbeTool implements AgentTool {

        private final AtomicInteger calls = new AtomicInteger();

        @Tool(name = TOOL_NAME, description = "Probe-Werkzeug fuer Telemetrie-Tests.")
        public String lookup(@ToolParam(description = "Suchbegriff") String query) {
            calls.incrementAndGet();
            return "Ergebnis: " + query;
        }
    }
}
