package biz.brumm.eval;

import biz.brumm.config.CompactionProperties;
import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.HookCallback;
import biz.brumm.domain.port.out.ToolPolicy;
import biz.brumm.domain.service.CompactionService;
import biz.brumm.infrastructure.adapter.out.ai.LlmCompactionService;
import biz.brumm.infrastructure.adapter.out.ai.ModelCallRetry;
import biz.brumm.infrastructure.adapter.out.ai.OllamaAiAdapter;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.content.Content;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Führt ein Eval-Szenario gegen den Ollama-Adapter mit einem skriptbaren {@code ChatModel} aus. */
final class OllamaEvalRunner implements EvalRunner {

    private static final ToolCallingManager TOOL_CALLING_MANAGER = DefaultToolCallingManager.builder().build();

    private final ScriptedChatModel model;
    private final OllamaAiAdapter adapter;

    OllamaEvalRunner(List<EvalStep> steps, List<AgentTool> tools, ToolPolicy policy, HookCallback hooks,
                     CompactionProperties compactionProperties, ChatMemory memory) {
        List<ChatResponse> responses = new ArrayList<>();
        for (EvalStep step : steps) {
            responses.add(toChatResponse(step));
        }
        this.model = ScriptedChatModel.of(responses);
        CompactionService compaction = compactionProperties == null
                ? null
                : new LlmCompactionService(model, compactionProperties);
        this.adapter = new OllamaAiAdapter(model, TOOL_CALLING_MANAGER, tools,
                EvalRunner.provider(null), memory, policy,
                EvalRunner.provider(hooks), EvalRunner.provider(compaction),
                EvalRunner.provider(null), EvalRunner.provider(null),
                new ModelCallRetry(new biz.brumm.config.AiRetryProperties(3, Duration.ofMillis(1))));
    }

    private static ChatResponse toChatResponse(EvalStep step) {
        if (step instanceof EvalStep.Answer answer) {
            return answer.promptTokens() > 0 || answer.completionTokens() > 0
                    ? ScriptedChatModel.answer(answer.text(), answer.promptTokens(), answer.completionTokens())
                    : ScriptedChatModel.answer(answer.text());
        }
        EvalStep.ToolCalls toolCalls = (EvalStep.ToolCalls) step;
        AssistantMessage.ToolCall[] calls = toolCalls.calls().stream()
                .map(call -> ScriptedChatModel.call(call.name(), call.argumentsJson()))
                .toArray(AssistantMessage.ToolCall[]::new);
        return ScriptedChatModel.toolCalls(calls);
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
        return model.callCount();
    }

    @Override
    public List<String> offeredTools(int callIndex) {
        if (!(model.prompt(callIndex).getOptions() instanceof ToolCallingChatOptions options)) {
            return List.of();
        }
        return options.getToolCallbacks().stream()
                .map(callback -> callback.getToolDefinition().name())
                .toList();
    }

    @Override
    public List<String> messageTexts(int callIndex) {
        return model.prompt(callIndex).getInstructions().stream()
                .filter(message -> !(message instanceof ToolResponseMessage))
                .map(Content::getText)
                .filter(text -> text != null && !text.isEmpty())
                .toList();
    }

    @Override
    public List<String> toolResults(int callIndex) {
        Prompt prompt = model.prompt(callIndex);
        return prompt.getInstructions().stream()
                .filter(ToolResponseMessage.class::isInstance)
                .map(ToolResponseMessage.class::cast)
                .flatMap(message -> message.getResponses().stream())
                .map(ToolResponseMessage.ToolResponse::responseData)
                .map(EvalRunner::unquote)
                .toList();
    }

    @Override
    public void close() {
        // nichts zu schließen
    }
}
