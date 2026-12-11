package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.model.CompactionResult;
import biz.brumm.domain.model.HookResult;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.model.ToolInvocation;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.HookCallback;
import biz.brumm.domain.port.out.ToolPolicy;
import biz.brumm.domain.service.AgentLoopLimitExceededException;
import biz.brumm.domain.service.CompactionService;
import biz.brumm.domain.service.MemoryVaultService;
import biz.brumm.infrastructure.adapter.out.plugin.NodeSidecarPluginRuntime;
import biz.brumm.infrastructure.mcp.McpToolRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "jclaw.ai", name = "provider", havingValue = "ollama", matchIfMissing = true)
public class OllamaAiAdapter implements AiProviderPort {

    private static final Logger log = LoggerFactory.getLogger(OllamaAiAdapter.class);

    private final ChatModel chatModel;
    private final ToolCallingManager toolCallingManager;
    private final ChatMemory chatMemory;
    private final List<ToolCallback> toolCallbacks;
    private final HookCallback hookCallback;
    private final CompactionService compactionService;
    private final MemoryVaultService memoryVaultService;
    private final ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider;
    /** Letzte gemessene Prompt-Größe je Konversation: die echte Token-Last für die Compaction. */
    private final Map<String, Integer> measuredPromptSizes = new ConcurrentHashMap<>();

    public OllamaAiAdapter(ChatModel chatModel, ToolCallingManager toolCallingManager, List<AgentTool> tools,
                           ObjectProvider<McpToolRegistry> mcpToolRegistry, ChatMemory chatMemory,
                           ToolPolicy toolPolicy, ObjectProvider<HookCallback> hookCallbackProvider,
                           ObjectProvider<CompactionService> compactionServiceProvider,
                           ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                           ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider) {
        this.chatModel = chatModel;
        this.toolCallingManager = toolCallingManager;
        this.chatMemory = chatMemory;
        this.hookCallback = hookCallbackProvider.getIfAvailable();
        this.compactionService = compactionServiceProvider.getIfAvailable();
        this.memoryVaultService = memoryVaultServiceProvider.getIfAvailable();
        this.nodeSidecarPluginRuntimeProvider = nodeSidecarPluginRuntimeProvider;
        List<ToolCallback> callbacks = new ArrayList<>(List.of(ToolCallbacks.from(tools.toArray())));
        McpToolRegistry mcpRegistry = mcpToolRegistry.getIfAvailable();
        if (mcpRegistry != null) {
            callbacks.addAll(mcpRegistry.toolCallbacks());
        }
        NodeSidecarPluginRuntime pluginRuntime = nodeSidecarPluginRuntimeProvider.getIfAvailable();
        if (pluginRuntime != null) {
            callbacks.addAll(pluginRuntime.toolCallbacks());
        }
        this.toolCallbacks = filterByPolicy(callbacks, toolPolicy);
    }

    private List<ToolCallback> filterByPolicy(List<ToolCallback> callbacks, ToolPolicy toolPolicy) {
        List<ToolCallback> enabled = callbacks.stream()
                .filter(callback -> toolPolicy.isToolEnabled(callback.getToolDefinition().name()))
                .toList();
        if (enabled.size() != callbacks.size()) {
            List<String> disabled = callbacks.stream()
                    .map(callback -> callback.getToolDefinition().name())
                    .filter(name -> !toolPolicy.isToolEnabled(name))
                    .toList();
            log.info("Tool-Policy deaktiviert {} Werkzeug(e): {}", disabled.size(), String.join(", ", disabled));
        }
        return List.copyOf(enabled);
    }

    @Override
    public AgentResponse execute(AgentCommand command, String systemPrompt, int maxIterations) {
        boolean hasContext = command.contextId() != null && !command.contextId().isBlank();
        int measuredPromptTokens = hasContext
                ? measuredPromptSizes.getOrDefault(command.contextId(), 0)
                : 0;

        // before_model_resolve (OpenClaw): beobachtet vor der Modell-/Provider-Auswahl.
        dispatchPluginHook("before_model_resolve", Map.<String, Object>of(
                "sessionId", command.contextId() == null ? "" : command.contextId(),
                "model", chatModel.getOptions() != null && chatModel.getOptions().getModel() != null
                        ? chatModel.getOptions().getModel() : "unknown",
                "provider", "ollama"));

        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(systemPrompt));
        if (hasContext) {
            List<Message> history = chatMemory.get(command.contextId());
            // Compaction: Ältere Nachrichten durch Zusammenfassung ersetzen
            if (compactionService != null && compactionService.isCompactionNeeded(history, measuredPromptTokens)) {
                // Writer-Trigger (P4-02): vollständige Konversation vor der Kompression
                // als Memory-Asset persistieren (H2 bleibt Quelle der Wahrheit).
                if (memoryVaultService != null && command.contextId() != null && !command.contextId().isBlank()) {
                    boolean stored = memoryVaultService.syncConversation(command.contextId());
                    log.info("Memory-Vault-Writer-Trigger vor Compaction: contextId={}, stored={}.",
                            command.contextId(), stored);
                }
                CompactionResult result = compactionService.compact(history);
                log.info("Compaction angewendet: {} entfernt, {} behalten.",
                        result.messagesRemoved(), result.messagesRetained());
                // Compacted Messages sind bereits als Text — als UserMessage rekonstruieren
                history = result.compactedMessages().stream()
                        .map(text -> (Message) new UserMessage(text))
                        .toList();
            }
            messages.addAll(history);
        }
        messages.add(new UserMessage(command.prompt()));

        // before_prompt_build (OpenClaw): beobachtet vor dem Zusammenbau des Prompts.
        dispatchPluginHook("before_prompt_build", Map.<String, Object>of(
                "sessionId", command.contextId() == null ? "" : command.contextId(),
                "messages", messages.size()));

        ChatOptions defaultOptions = chatModel.getOptions();
        ToolCallingChatOptions.Builder<?> builder = defaultOptions instanceof ToolCallingChatOptions toolCallingOptions
                ? toolCallingOptions.mutate()
                : ToolCallingChatOptions.builder().model(defaultOptions.getModel());
        ChatOptions options = builder.toolCallbacks(toolCallbacks).build();

        List<ToolInvocation> toolInvocations = new ArrayList<>();
        Prompt prompt = new Prompt(messages, options);
        int iterations = 0;
        TokenUsage usage = TokenUsage.NONE;
        int lastPromptTokens = 0;

        for (; iterations < maxIterations; iterations++) {
            ChatResponse response = chatModel.call(prompt);
            TokenUsage callUsage = usageOf(response);
            usage = usage.plus(callUsage);
            if (callUsage.promptTokens() > 0) {
                lastPromptTokens = callUsage.promptTokens();
            }
            AssistantMessage assistantMessage = response.getResult().getOutput();

            if (!assistantMessage.hasToolCalls()) {
                log.info("Agent abgeschlossen nach {} Iteration(en) und {} Tool-Aufruf(en).",
                        iterations + 1, toolInvocations.size());
                if (hasContext) {
                    storeConversation(prompt, assistantMessage, command.contextId());
                    rememberPromptSize(command.contextId(), lastPromptTokens);
                }
                logUsage(usage, iterations + 1);
                return new AgentResponse(assistantMessage.getText(), Instant.now(), toolInvocations, iterations + 1, null,
                        usage);
            }

            // before_tool_call Hooks für jeden Tool-Aufruf
            if (hookCallback != null) {
                boolean blocked = false;
                for (AssistantMessage.ToolCall toolCall : assistantMessage.getToolCalls()) {
                    HookResult hookResult = hookCallback.beforeToolCall(toolCall.name(), toolCall.arguments());
                    if (!hookResult.allowed()) {
                        log.info("Tool-Aufruf '{}' blockiert durch Hook '{}': {}", toolCall.name(),
                                hookResult.hookName(), hookResult.output());
                        blocked = true;
                        break;
                    }
                }
                if (blocked) {
                    logUsage(usage, iterations + 1);
                    return new AgentResponse("Tool-Aufruf blockiert durch Hook.",
                            Instant.now(), toolInvocations, iterations + 1, null, usage);
                }
            }

            ToolExecutionResult toolExecutionResult = toolCallingManager.executeToolCalls(prompt, response);
            recordToolInvocations(assistantMessage, toolExecutionResult, toolInvocations);

            // after_tool_call Hooks
            if (hookCallback != null) {
                for (AssistantMessage.ToolCall toolCall : assistantMessage.getToolCalls()) {
                    String result = findToolResult(toolExecutionResult, toolCall.id());
                    hookCallback.afterToolCall(toolCall.name(), result);
                }
            }

            prompt = new Prompt(toolExecutionResult.conversationHistory(), options);
        }

        log.warn("Agent hat nach {} Iteration(en) keine finale Antwort geliefert.", maxIterations);
        throw new AgentLoopLimitExceededException(maxIterations);
    }

    /** Liest den vom Provider gemeldeten Verbrauch (Ollama: {@code prompt_eval_count}/{@code eval_count}). */
    private static TokenUsage usageOf(ChatResponse response) {
        if (response == null || response.getMetadata() == null) {
            return TokenUsage.NONE;
        }
        Usage usage = response.getMetadata().getUsage();
        if (usage == null) {
            return TokenUsage.NONE;
        }
        return new TokenUsage(
                usage.getPromptTokens() == null ? 0 : usage.getPromptTokens(),
                usage.getCompletionTokens() == null ? 0 : usage.getCompletionTokens());
    }

    /** Merkt sich die gemessene Prompt-Größe, damit die nächste Compaction-Prüfung echte Tokens nutzt. */
    private void rememberPromptSize(String contextId, int promptTokens) {
        if (contextId == null || contextId.isBlank() || promptTokens <= 0) {
            return;
        }
        measuredPromptSizes.put(contextId, promptTokens);
    }

    private void logUsage(TokenUsage usage, int iterations) {
        if (usage.isEmpty()) {
            return;
        }
        log.info("Token-Verbrauch nach {} Iteration(en): prompt={}, completion={}, gesamt={}.",
                iterations, usage.promptTokens(), usage.completionTokens(), usage.totalTokens());
    }

    private void storeConversation(Prompt finalPrompt, AssistantMessage finalAnswer, String contextId) {
        List<Message> conversation = new ArrayList<>(finalPrompt.getInstructions().stream()
                .filter(message -> !(message instanceof SystemMessage))
                .toList());
        conversation.add(finalAnswer);

        chatMemory.clear(contextId);
        chatMemory.add(contextId, List.copyOf(conversation));
        log.info("Konversation für contextId '{}' mit {} Nachricht(en) gespeichert.", contextId, conversation.size());
    }

    private void recordToolInvocations(AssistantMessage assistantMessage, ToolExecutionResult toolExecutionResult,
                                       List<ToolInvocation> target) {
        for (AssistantMessage.ToolCall toolCall : assistantMessage.getToolCalls()) {
            String result = findToolResult(toolExecutionResult, toolCall.id());
            target.add(new ToolInvocation(toolCall.name(), toolCall.arguments(), result));
            log.info("Tool-Aufruf: {} (Argumente={}) -> {}", toolCall.name(), toolCall.arguments(), result);
            // tool_result_persist (OpenClaw): beobachtet nach dem Ausführen eines Plugin-Tools.
            dispatchPluginHook("tool_result_persist", Map.of("tool", toolCall.name(), "arguments", toolCall.arguments(),
                    "result", result));
        }
    }

    /** Dispatcht einen Plugin-Hook, falls eine Plugin-Runtime verfügbar ist (No-op sonst). */
    private void dispatchPluginHook(String event, Map<String, Object> ctx) {
        NodeSidecarPluginRuntime runtime = nodeSidecarPluginRuntimeProvider.getIfAvailable();
        if (runtime != null) {
            runtime.dispatch(event, ctx);
        }
    }

    private String findToolResult(ToolExecutionResult toolExecutionResult, String toolCallId) {
        for (Message message : toolExecutionResult.conversationHistory()) {
            if (message instanceof ToolResponseMessage toolResponseMessage) {
                for (ToolResponseMessage.ToolResponse toolResponse : toolResponseMessage.getResponses()) {
                    if (toolResponse.id().equals(toolCallId)) {
                        return toolResponse.responseData();
                    }
                }
            }
        }
        return "kein Ergebnis";
    }
}
