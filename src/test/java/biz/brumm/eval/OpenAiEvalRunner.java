package biz.brumm.eval;

import biz.brumm.config.CompactionProperties;
import biz.brumm.config.OpenAiProperties;
import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.HookCallback;
import biz.brumm.domain.port.out.ToolPolicy;
import biz.brumm.domain.service.CompactionService;
import biz.brumm.infrastructure.adapter.out.ai.LlmCompactionService;
import biz.brumm.infrastructure.adapter.out.ai.ModelCallRetry;
import biz.brumm.infrastructure.adapter.out.ai.OpenAiCompatibleAiAdapter;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Führt ein Eval-Szenario gegen den OpenAI-kompatiblen Adapter aus. Ein lokaler HTTP-Server
 * spielt die Skript-Schritte als Chat-Completions-Antworten ab; die Compaction nutzt denselben
 * Schritt-Vorrat über ein eigenes {@code ChatModel}.
 */
final class OpenAiEvalRunner implements EvalRunner {

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<EvalStep> steps;
    private final AtomicInteger position = new AtomicInteger();
    private final List<ModelCall> calls = Collections.synchronizedList(new ArrayList<>());
    private final HttpServer server;
    private final OpenAiCompatibleAiAdapter adapter;

    OpenAiEvalRunner(List<EvalStep> steps, List<AgentTool> tools, ToolPolicy policy, HookCallback hooks,
                     CompactionProperties compactionProperties, ChatMemory memory) {
        this.steps = List.copyOf(steps);
        CompactionService compaction = compactionProperties == null
                ? null
                : new LlmCompactionService(new QueuedChatModel(), compactionProperties);
        this.server = startServer();
        OpenAiProperties properties = new OpenAiProperties(
                "http://127.0.0.1:" + server.getAddress().getPort(), "test-key", "scripted-model");
        this.adapter = new OpenAiCompatibleAiAdapter(properties, tools, EvalRunner.provider(null), memory, policy,
                EvalRunner.provider(hooks), EvalRunner.provider(compaction),
                EvalRunner.provider(null), EvalRunner.provider(null),
                new ModelCallRetry(new biz.brumm.config.AiRetryProperties(3, Duration.ofMillis(1))));
    }

    private HttpServer startServer() {
        try {
            HttpServer httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            httpServer.createContext("/v1/chat/completions", this::handle);
            httpServer.setExecutor(Executors.newSingleThreadExecutor());
            httpServer.start();
            return httpServer;
        } catch (IOException e) {
            throw new IllegalStateException("Testserver für OpenAI-Antworten nicht gestartet", e);
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            JsonNode request = mapper.readTree(exchange.getRequestBody().readAllBytes());
            calls.add(callOf(request));
            byte[] body = responseFor(nextStep()).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        } catch (RuntimeException e) {
            byte[] body = ("{\"error\":\"" + e.getMessage() + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, body.length);
            exchange.getResponseBody().write(body);
        } finally {
            exchange.close();
        }
    }

    private EvalStep nextStep() {
        int index = position.getAndIncrement();
        if (index >= steps.size()) {
            throw new IllegalStateException("Skript erschöpft: Aufruf #" + (index + 1)
                    + " hat keine Antwort mehr (Skript: " + steps.size() + ").");
        }
        return steps.get(index);
    }

    private String responseFor(EvalStep step) {
        ObjectNode root = mapper.createObjectNode();
        ObjectNode choice = root.putArray("choices").addObject();
        choice.put("finish_reason", "stop");
        ObjectNode message = choice.putObject("message");
        message.put("role", "assistant");
        if (step instanceof EvalStep.Answer answer) {
            message.put("content", answer.text());
            if (answer.promptTokens() > 0 || answer.completionTokens() > 0) {
                ObjectNode usage = root.putObject("usage");
                usage.put("prompt_tokens", answer.promptTokens());
                usage.put("completion_tokens", answer.completionTokens());
                usage.put("total_tokens", answer.promptTokens() + answer.completionTokens());
            }
        } else {
            message.putNull("content");
            ArrayNode toolCalls = message.putArray("tool_calls");
            for (EvalStep.ToolCall call : ((EvalStep.ToolCalls) step).calls()) {
                ObjectNode toolCall = toolCalls.addObject();
                toolCall.put("id", "call-" + position.get() + "-" + (toolCalls.size()));
                toolCall.put("type", "function");
                ObjectNode function = toolCall.putObject("function");
                function.put("name", call.name());
                function.put("arguments", call.argumentsJson());
            }
        }
        return mapper.writeValueAsString(root);
    }

    private ModelCall callOf(JsonNode request) {
        List<String> texts = new ArrayList<>();
        List<String> toolResults = new ArrayList<>();
        for (JsonNode message : request.path("messages")) {
            String role = message.path("role").asText();
            String content = message.hasNonNull("content") ? message.get("content").asText() : "";
            if ("tool".equals(role)) {
                toolResults.add(EvalRunner.unquote(content));
            } else if (!content.isBlank()) {
                texts.add(content);
            }
        }
        List<String> offered = new ArrayList<>();
        for (JsonNode tool : request.path("tools")) {
            offered.add(tool.path("function").path("name").asText());
        }
        return new ModelCall(texts, toolResults, offered);
    }

    @Override
    public AgentResponse run(String prompt, String contextId, int maxIterations) {
        return adapter.execute(new AgentCommand(prompt, contextId), EvalRunner.SYSTEM_PROMPT, maxIterations);
    }

    @Override
    public AiProviderPort provider() {
        return adapter;
    }

    @Override
    public int modelCalls() {
        return calls.size();
    }

    @Override
    public List<String> offeredTools(int callIndex) {
        return call(callIndex).offeredTools();
    }

    @Override
    public List<String> messageTexts(int callIndex) {
        return call(callIndex).texts();
    }

    @Override
    public List<String> toolResults(int callIndex) {
        return call(callIndex).toolResults();
    }

    private ModelCall call(int callIndex) {
        synchronized (calls) {
            return calls.get(callIndex);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /** Ein aufgezeichneter Modellaufruf (HTTP-Aufruf oder Compaction). */
    private record ModelCall(List<String> texts, List<String> toolResults, List<String> offeredTools) {
    }

    /** ChatModel für die Compaction: zieht die nächste Skript-Antwort aus demselben Vorrat. */
    private final class QueuedChatModel implements ChatModel {

        @Override
        public ChatResponse call(Prompt prompt) {
            EvalStep step = nextStep();
            if (!(step instanceof EvalStep.Answer answer)) {
                throw new IllegalStateException("Compaction erwartet eine Textantwort, das Skript liefert einen Tool-Aufruf.");
            }
            calls.add(new ModelCall(textsOf(prompt), toolResultsOf(prompt), List.of()));
            return ScriptedChatModel.answer(answer.text(), answer.promptTokens(), answer.completionTokens());
        }

        @Override
        public ChatOptions getOptions() {
            return ToolCallingChatOptions.builder().model("scripted-model").build();
        }

        private List<String> textsOf(Prompt prompt) {
            List<String> texts = new ArrayList<>();
            for (Message message : prompt.getInstructions()) {
                String text = message.getText();
                if (!(message instanceof ToolResponseMessage) && text != null && !text.isEmpty()) {
                    texts.add(text);
                }
            }
            return texts;
        }

        private List<String> toolResultsOf(Prompt prompt) {
            List<String> results = new ArrayList<>();
            for (Message message : prompt.getInstructions()) {
                if (message instanceof ToolResponseMessage toolResponses) {
                    for (ToolResponseMessage.ToolResponse response : toolResponses.getResponses()) {
                        results.add(EvalRunner.unquote(response.responseData()));
                    }
                }
            }
            return results;
        }
    }
}
