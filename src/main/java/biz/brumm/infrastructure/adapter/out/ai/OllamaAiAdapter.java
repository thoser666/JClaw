package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.CompactionResult;
import biz.brumm.domain.model.RunBudget;
import biz.brumm.domain.model.HookResult;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.model.ToolInvocation;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.HookCallback;
import biz.brumm.domain.port.out.TelemetryPort;
import biz.brumm.domain.port.out.ToolPolicy;
import biz.brumm.domain.service.AgentLoopLimitExceededException;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.CallerContextHolder;
import biz.brumm.domain.service.CompactionService;
import biz.brumm.domain.service.MemoryVaultService;
import biz.brumm.domain.service.PromptInjectionGuard;
import biz.brumm.domain.service.RunBudgetContext;
import biz.brumm.domain.service.TaintContext;
import biz.brumm.domain.service.TaintTracker;
import biz.brumm.domain.service.ToolApprovalService;
import biz.brumm.config.AiFallbackProperties;
import biz.brumm.config.RunBudgetProperties;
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
import org.springframework.ai.chat.model.Generation;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "jclaw.ai", name = "provider", havingValue = "ollama", matchIfMissing = true)
public class OllamaAiAdapter implements AiProviderPort {

    private static final Logger log = LoggerFactory.getLogger(OllamaAiAdapter.class);

    /**
     * Antwort an das Modell, wenn es ein Werkzeug aufruft, das die Policy gesperrt hat oder das
     * es nicht gibt. Der Lauf läuft weiter, statt mit einer Ausnahme abzubrechen.
     */
    private static final String UNAVAILABLE_TOOL_RESPONSE =
            "Werkzeug '%s' ist nicht verfügbar (durch die Tool-Policy gesperrt oder unbekannt). "
                    + "Der Aufruf wurde nicht ausgeführt.";
    private static final Set<String> WEB_TOOL_NAMES = Set.of("web_fetch", "web_search");

    private final ChatModel chatModel;
    private final ToolCallingManager toolCallingManager;
    private final ChatMemory chatMemory;
    private final List<ToolCallback> toolCallbacks;
    private final HookCallback hookCallback;
    private final CompactionService compactionService;
    private final MemoryVaultService memoryVaultService;
    private final ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider;
    private final ModelCallRetry modelCallRetry;
    private final PromptInjectionGuard promptInjectionGuard;
    private final AuditService auditService;
    private final RunBudgetProperties runBudgetProperties;
    private final TelemetryPort telemetry;
    private final AiFallbackProperties aiFallbackProperties;
    private final TaintTracker taintTracker;
    private final ToolApprovalService approvalService;
    private final McpToolRegistry mcpRegistry;
    private final Set<String> mcpToolNames;
    private final Set<String> mcpReadOnlyNames;
    /** Letzte gemessene Prompt-Größe je Konversation: die echte Token-Last für die Compaction. */
    private final Map<String, Integer> measuredPromptSizes = new ConcurrentHashMap<>();

    public OllamaAiAdapter(ChatModel chatModel, ToolCallingManager toolCallingManager, List<AgentTool> tools,
                           ObjectProvider<McpToolRegistry> mcpToolRegistry, ChatMemory chatMemory,
                           ToolPolicy toolPolicy, ObjectProvider<HookCallback> hookCallbackProvider,
                           ObjectProvider<CompactionService> compactionServiceProvider,
                           ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                           ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider,
                           ModelCallRetry modelCallRetry) {
        this(chatModel, toolCallingManager, tools, mcpToolRegistry, chatMemory, toolPolicy,
                hookCallbackProvider, compactionServiceProvider, memoryVaultServiceProvider,
                nodeSidecarPluginRuntimeProvider, modelCallRetry, null, (AuditService) null);
    }

    public OllamaAiAdapter(ChatModel chatModel, ToolCallingManager toolCallingManager, List<AgentTool> tools,
                           ObjectProvider<McpToolRegistry> mcpToolRegistry, ChatMemory chatMemory,
                           ToolPolicy toolPolicy, ObjectProvider<HookCallback> hookCallbackProvider,
                           ObjectProvider<CompactionService> compactionServiceProvider,
                           ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                           ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider,
                           ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard) {
        this(chatModel, toolCallingManager, tools, mcpToolRegistry, chatMemory, toolPolicy,
                hookCallbackProvider, compactionServiceProvider, memoryVaultServiceProvider,
                nodeSidecarPluginRuntimeProvider, modelCallRetry, promptInjectionGuard, (AuditService) null);
    }

    @SuppressWarnings({"deprecation", "java:S1874"})
    public OllamaAiAdapter(ChatModel chatModel, ToolCallingManager toolCallingManager, List<AgentTool> tools,
                           ObjectProvider<McpToolRegistry> mcpToolRegistry, ChatMemory chatMemory,
                           ToolPolicy toolPolicy, ObjectProvider<HookCallback> hookCallbackProvider,
                           ObjectProvider<CompactionService> compactionServiceProvider,
                           ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                           ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider,
                           ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                           AuditService auditService) {
        this(chatModel, toolCallingManager, tools, mcpToolRegistry, chatMemory, toolPolicy,
                hookCallbackProvider, compactionServiceProvider, memoryVaultServiceProvider,
                nodeSidecarPluginRuntimeProvider, modelCallRetry, promptInjectionGuard, auditService,
                RunBudgetProperties.defaults());
    }

    @SuppressWarnings({"deprecation", "java:S1874"})
    public OllamaAiAdapter(ChatModel chatModel, ToolCallingManager toolCallingManager, List<AgentTool> tools,
                           ObjectProvider<McpToolRegistry> mcpToolRegistry, ChatMemory chatMemory,
                           ToolPolicy toolPolicy, ObjectProvider<HookCallback> hookCallbackProvider,
                           ObjectProvider<CompactionService> compactionServiceProvider,
                           ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                           ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider,
                           ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                           AiFallbackProperties aiFallbackProperties) {
        this(chatModel, toolCallingManager, tools, mcpToolRegistry, chatMemory, toolPolicy,
                hookCallbackProvider, compactionServiceProvider, memoryVaultServiceProvider,
                nodeSidecarPluginRuntimeProvider, modelCallRetry, promptInjectionGuard, null,
                RunBudgetProperties.defaults(), TelemetryPort.noop(), aiFallbackProperties, null, null);
    }

    @SuppressWarnings({"deprecation", "java:S1874"})
    public OllamaAiAdapter(ChatModel chatModel, ToolCallingManager toolCallingManager, List<AgentTool> tools,
                           ObjectProvider<McpToolRegistry> mcpToolRegistry, ChatMemory chatMemory,
                           ToolPolicy toolPolicy, ObjectProvider<HookCallback> hookCallbackProvider,
                           ObjectProvider<CompactionService> compactionServiceProvider,
                           ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                           ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider,
                           ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                           AuditService auditService, RunBudgetProperties runBudgetProperties) {
        this(chatModel, toolCallingManager, tools, mcpToolRegistry, chatMemory, toolPolicy,
                hookCallbackProvider, compactionServiceProvider, memoryVaultServiceProvider,
                nodeSidecarPluginRuntimeProvider, modelCallRetry, promptInjectionGuard, auditService,
                runBudgetProperties, TelemetryPort.noop(), AiFallbackProperties.defaults(), null, null);
    }

    @SuppressWarnings({"deprecation", "java:S1874"})
    public OllamaAiAdapter(ChatModel chatModel, ToolCallingManager toolCallingManager, List<AgentTool> tools,
                           ObjectProvider<McpToolRegistry> mcpToolRegistry, ChatMemory chatMemory,
                           ToolPolicy toolPolicy, ObjectProvider<HookCallback> hookCallbackProvider,
                           ObjectProvider<CompactionService> compactionServiceProvider,
                           ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                           ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider,
                           ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                           AuditService auditService, RunBudgetProperties runBudgetProperties,
                           TelemetryPort telemetry) {
        this(chatModel, toolCallingManager, tools, mcpToolRegistry, chatMemory, toolPolicy,
                hookCallbackProvider, compactionServiceProvider, memoryVaultServiceProvider,
                nodeSidecarPluginRuntimeProvider, modelCallRetry, promptInjectionGuard, auditService,
                runBudgetProperties, telemetry, AiFallbackProperties.defaults(), null, null);
    }

    public OllamaAiAdapter(ChatModel chatModel, ToolCallingManager toolCallingManager, List<AgentTool> tools,
                           ObjectProvider<McpToolRegistry> mcpToolRegistry, ChatMemory chatMemory,
                           ToolPolicy toolPolicy, ObjectProvider<HookCallback> hookCallbackProvider,
                           ObjectProvider<CompactionService> compactionServiceProvider,
                           ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                           ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider,
                           ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                           AuditService auditService, RunBudgetProperties runBudgetProperties,
                           TelemetryPort telemetry, TaintTracker taintTracker) {
        this(chatModel, toolCallingManager, tools, mcpToolRegistry, chatMemory, toolPolicy,
                hookCallbackProvider, compactionServiceProvider, memoryVaultServiceProvider,
                nodeSidecarPluginRuntimeProvider, modelCallRetry, promptInjectionGuard, auditService,
                runBudgetProperties, telemetry, AiFallbackProperties.defaults(), taintTracker, null);
    }

    public OllamaAiAdapter(ChatModel chatModel, ToolCallingManager toolCallingManager, List<AgentTool> tools,
                           ObjectProvider<McpToolRegistry> mcpToolRegistry, ChatMemory chatMemory,
                           ToolPolicy toolPolicy, ObjectProvider<HookCallback> hookCallbackProvider,
                           ObjectProvider<CompactionService> compactionServiceProvider,
                           ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                           ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider,
                           ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                           AuditService auditService, RunBudgetProperties runBudgetProperties,
                           TelemetryPort telemetry, AiFallbackProperties aiFallbackProperties,
                           TaintTracker taintTracker) {
        this(chatModel, toolCallingManager, tools, mcpToolRegistry, chatMemory, toolPolicy,
                hookCallbackProvider, compactionServiceProvider, memoryVaultServiceProvider,
                nodeSidecarPluginRuntimeProvider, modelCallRetry, promptInjectionGuard, auditService,
                runBudgetProperties, telemetry, aiFallbackProperties, taintTracker, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    @SuppressWarnings({"deprecation", "java:S1874"})
    public OllamaAiAdapter(ChatModel chatModel, ToolCallingManager toolCallingManager, List<AgentTool> tools,
                           ObjectProvider<McpToolRegistry> mcpToolRegistry, ChatMemory chatMemory,
                           ToolPolicy toolPolicy, ObjectProvider<HookCallback> hookCallbackProvider,
                           ObjectProvider<CompactionService> compactionServiceProvider,
                           ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                           ObjectProvider<NodeSidecarPluginRuntime> nodeSidecarPluginRuntimeProvider,
                           ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                           AuditService auditService, RunBudgetProperties runBudgetProperties,
                           TelemetryPort telemetry, AiFallbackProperties aiFallbackProperties,
                           TaintTracker taintTracker, ToolApprovalService approvalService) {
        this.chatModel = chatModel;
        this.toolCallingManager = toolCallingManager;
        this.chatMemory = chatMemory;
        this.hookCallback = hookCallbackProvider.getIfAvailable();
        this.compactionService = compactionServiceProvider.getIfAvailable();
        this.memoryVaultService = memoryVaultServiceProvider.getIfAvailable();
        this.nodeSidecarPluginRuntimeProvider = nodeSidecarPluginRuntimeProvider;
        this.modelCallRetry = modelCallRetry;
        this.promptInjectionGuard = promptInjectionGuard;
        this.auditService = auditService;
        this.runBudgetProperties = runBudgetProperties == null
                ? RunBudgetProperties.defaults() : runBudgetProperties;
        this.telemetry = telemetry == null ? TelemetryPort.noop() : telemetry;
        this.aiFallbackProperties = aiFallbackProperties == null
                ? AiFallbackProperties.defaults() : aiFallbackProperties;
        this.taintTracker = taintTracker == null ? TaintTracker.disabled() : taintTracker;
        this.approvalService = approvalService;
        List<ToolCallback> callbacks = new ArrayList<>(List.of(ToolCallbacks.from(tools.toArray())));
        this.mcpRegistry = mcpToolRegistry.getIfAvailable();
        List<ToolCallback> mcpCallbacks = mcpRegistry == null ? List.of() : mcpRegistry.toolCallbacks();
        Set<String> readOnlyNames = mcpRegistry == null ? null : mcpRegistry.readOnlyToolNames();
        this.mcpReadOnlyNames = readOnlyNames == null ? Set.of() : readOnlyNames;
        callbacks.addAll(mcpCallbacks);
        this.mcpToolNames = mcpCallbacks.stream()
                .map(callback -> callback.getToolDefinition().name())
                .collect(Collectors.toUnmodifiableSet());
        NodeSidecarPluginRuntime pluginRuntime = nodeSidecarPluginRuntimeProvider.getIfAvailable();
        if (pluginRuntime != null) {
            callbacks.addAll(pluginRuntime.toolCallbacks());
        }
        this.toolCallbacks = filterByPolicy(callbacks, toolPolicy).stream()
                .map(callback -> (ToolCallback) new BudgetedToolCallback(callback, this.telemetry,
                        this.approvalService, isMcpReadOnly(callback)))
                .toList();
    }

    private boolean isMcpReadOnly(ToolCallback callback) {
        return this.mcpReadOnlyNames.contains(callback.getToolDefinition().name());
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
        RunBudget budget = command.budget() == null ? runBudgetProperties.newBudget() : command.budget();
        RunBudgetContext.Scope scope = RunBudgetContext.activate(budget);
        CallerContext caller = command.caller() != null
                ? command.caller() : CallerContextHolder.currentOrDefault();
        CallerContextHolder.Scope callerScope = CallerContextHolder.activate(caller);
        String effectiveRunId = command.runId() == null ? UUID.randomUUID().toString() : command.runId();
        TaintContext.Scope taintScope = taintTracker.isEnabled()
                ? TaintContext.activate(TaintContext.inheritCurrent(), effectiveRunId) : null;
        try {
        if (promptInjectionGuard != null) {
            PromptInjectionGuard.CheckResult promptCheck =
                    promptInjectionGuard.check("prompt", command.prompt());
            if (promptCheck.blocked()) {
                return new AgentResponse(promptInjectionGuard.blockMessage(promptCheck), Instant.now(), List.of(), 0,
                        null, TokenUsage.NONE);
            }
        }
        boolean hasContext = command.contextId() != null && !command.contextId().isBlank();
        int measuredPromptTokens = hasContext
                ? measuredPromptSizes.getOrDefault(command.contextId(), 0)
                : 0;

        // before_model_resolve (OpenClaw): beobachtet vor der Modell-/Provider-Auswahl.
        dispatchPluginHook("before_model_resolve", Map.<String, Object>of(
                "sessionId", command.contextId() == null ? "" : command.contextId(),
                "model", Objects.requireNonNullElse(chatModel.getOptions().getModel(), "unknown"),
                "provider", "ollama"));

        List<Message> messages = new ArrayList<>();
        String effectiveSystemPrompt = promptInjectionGuard == null
                ? systemPrompt : promptInjectionGuard.augmentSystemPrompt(systemPrompt);
        messages.add(new SystemMessage(effectiveSystemPrompt));
        if (hasContext) {
            List<Message> history = chatMemory.get(command.contextId());
            taintTracker.restoreFromHistory(history, mcpToolNames);
            // Compaction: Ältere Nachrichten durch Zusammenfassung ersetzen
            if (compactionService != null && compactionService.isCompactionNeeded(history, measuredPromptTokens)) {
                // Writer-Trigger (P4-02): vollständige Konversation vor der Kompression
                // als Memory-Asset persistieren (H2 bleibt Quelle der Wahrheit).
                if (memoryVaultService != null) {
                    boolean stored = memoryVaultService.syncConversation(command.contextId());
                    log.info("Memory-Vault-Writer-Trigger vor Compaction: contextId={}, stored={}.",
                            command.contextId(), stored);
                }
                budget.beforeModelCall();
                List<Message> historyToCompact = history;
                CompactionResult result = ModelCallTelemetry.call(telemetry, "ollama",
                        () -> modelCallRetry.call("Compaction", () -> compactionService.compact(historyToCompact)),
                        compaction -> TokenUsage.NONE);
                budget.afterModelCall(0);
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

        // Rechte des Aufrufers (P4-31): nur freigegebene Werkzeuge werden dem Modell angeboten.
        List<ToolCallback> policyCallbacks = toolCallbacks.stream()
                .filter(callback -> caller.allowsTool(callback.getToolDefinition().name()))
                .toList();
        List<ToolCallback> runToolCallbacks = policyCallbacks.stream()
                .filter(callback -> isAllowedByConsent(callback.getToolDefinition().name()))
                .toList();
        Set<String> runToolNames = runToolCallbacks.stream()
                .map(callback -> callback.getToolDefinition().name())
                .collect(Collectors.toUnmodifiableSet());

        ModelFallbackChain route = ModelFallbackChain.create(
                chatModel.getOptions().getModel(), aiFallbackProperties);

        List<ToolInvocation> toolInvocations = new ArrayList<>();
        Prompt prompt = new Prompt(messages, buildChatOptions(route.current(), runToolCallbacks));
        int iterations = 0;
        TokenUsage usage = TokenUsage.NONE;
        int lastPromptTokens = 0;

        for (; iterations < maxIterations; iterations++) {
            ChatAttempt attempt = callOllamaWithFallback(
                    prompt, runToolCallbacks, route, budget, toolInvocations.size());
            ChatResponse response = attempt.response();
            prompt = attempt.prompt();
            TokenUsage callUsage = usageOf(response);
            usage = usage.plus(callUsage);
            budget.afterModelCall(callUsage.totalTokens());
            if (callUsage.promptTokens() > 0) {
                lastPromptTokens = callUsage.promptTokens();
            }
            Generation result = Objects.requireNonNull(
                    response.getResult(), "Ollama-Antwort enthält kein Ergebnis.");
            AssistantMessage assistantMessage = result.getOutput();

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
                        auditToolCall(toolCall.name(), AuditOutcome.BLOCKED, command.contextId(),
                                Map.of("reason", "hook", "hook",
                                        hookResult.hookName() == null ? "" : hookResult.hookName()));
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

            List<AssistantMessage.ToolCall> toolCalls = assistantMessage.getToolCalls();
            List<String> unavailableTools = toolCalls.stream()
                    .map(AssistantMessage.ToolCall::name)
                    .filter(name -> runToolNames.stream().noneMatch(toolName -> toolName.equals(name)))
                    .distinct()
                    .toList();

            Map<String, String> resultsById = new LinkedHashMap<>();
            List<Message> nextInstructions;
            if (unavailableTools.isEmpty()) {
                ToolExecutionResult toolExecutionResult = toolCallingManager.executeToolCalls(prompt, response);
                collectToolResults(toolExecutionResult.conversationHistory(), resultsById);
                nextInstructions = toolExecutionResult.conversationHistory();
            } else {
                // Gesperrte oder unbekannte Werkzeuge dürfen den Lauf nicht abbrechen: das Modell
                // bekommt eine Fehlermeldung als Tool-Ergebnis und kann weiterarbeiten.
                log.warn("Modell rief nicht verfügbare Werkzeuge auf: {}. Aufrufe werden abgewiesen.",
                        String.join(", ", unavailableTools));
                executeBlockedDirectToolCalls(toolCalls, runToolNames, policyCallbacks, resultsById);
                nextInstructions = executeAvailableToolCalls(prompt, response, assistantMessage, resultsById, runToolNames);
            }

            budget.afterToolCall();
            recordToolInvocations(toolCalls, resultsById, toolInvocations, command.contextId(), runToolNames);
            markToolTaint(toolCalls, resultsById, runToolNames);

            // Prompt-Injection-Schutz: Tool-Ergebnisse pruefen, bevor sie zurueck ans Modell gehen.
            if (promptInjectionGuard != null) {
                List<String> toolNames = toolCalls.stream().map(AssistantMessage.ToolCall::name).toList();
                List<String> toolResults = toolCalls.stream().map(tc -> resolveResult(tc, resultsById, runToolNames)).toList();
                PromptInjectionGuard.CheckResult toolCheck =
                        promptInjectionGuard.checkToolResults(toolNames, toolResults);
                if (toolCheck.blocked()) {
                    log.warn("Prompt-Injection-Schutz blockiert naechste Iteration nach Tool-Ergebnis.");
                    logUsage(usage, iterations + 1);
                    return new AgentResponse(promptInjectionGuard.blockMessage(toolCheck), Instant.now(),
                            toolInvocations, iterations + 1, null, usage);
                }
                nextInstructions = wrapToolResults(nextInstructions, toolCalls, promptInjectionGuard);
            }

            // after_tool_call Hooks
            if (hookCallback != null) {
                for (AssistantMessage.ToolCall toolCall : toolCalls) {
                    hookCallback.afterToolCall(toolCall.name(), resolveResult(toolCall, resultsById, runToolNames));
                }
            }

            prompt = new Prompt(nextInstructions, prompt.getOptions());
        }

        log.warn("Agent hat nach {} Iteration(en) keine finale Antwort geliefert.", maxIterations);
        throw new AgentLoopLimitExceededException(maxIterations);
        } finally {
            if (taintScope != null) {
                taintScope.close();
            }
            callerScope.close();
            scope.close();
        }
    }

    /** Markiert den Lauf nach nicht-leeren Ergebnissen von Web- oder MCP-Tools als tainted. */
    private void markToolTaint(List<AssistantMessage.ToolCall> toolCalls, Map<String, String> resultsById,
                               Set<String> availableToolNames) {
        if (!taintTracker.isEnabled()) {
            return;
        }
        for (AssistantMessage.ToolCall toolCall : toolCalls) {
            String result = resolveResult(toolCall, resultsById, availableToolNames);
            boolean available = availableToolNames.contains(toolCall.name());
            if (available && result != null && !result.isBlank()) {
                markToolResult(toolCall.name(), toolCall.arguments());
            }
        }
    }

    private void markToolResult(String toolName, String arguments) {
        if (WEB_TOOL_NAMES.contains(toolName)) {
            taintTracker.markWebResult(toolName, arguments);
        } else if (mcpToolNames.contains(toolName) && isAllowedByConsent(toolName)) {
            taintTracker.markMcpResult(toolName);
        }
    }

    private boolean isAllowedByConsent(String toolName) {
        return mcpRegistry == null || mcpRegistry.isToolAllowedByConsent(toolName);
    }

    /**
     * Ruft bei einem direkten Modellaufruf eines nicht freigegebenen MCP-Tools den
     * umhuellten Callback auf: er blockiert fail-closed, auditiert und liefert die Meldung.
     */
    private void executeBlockedDirectToolCalls(List<AssistantMessage.ToolCall> toolCalls,
                                               Set<String> availableToolNames,
                                               List<ToolCallback> policyCallbacks,
                                               Map<String, String> resultsById) {
        for (AssistantMessage.ToolCall toolCall : toolCalls) {
            if (!availableToolNames.contains(toolCall.name())) {
                ToolCallback callback = findCallback(policyCallbacks, toolCall.name());
                if (callback != null) {
                    resultsById.put(toolCall.id(), callback.call(toolCall.arguments()));
                }
            }
        }
    }

    private static ToolCallback findCallback(List<ToolCallback> callbacks, String name) {
        for (ToolCallback callback : callbacks) {
            if (callback.getToolDefinition().name().equals(name)) {
                return callback;
            }
        }
        return null;
    }

    private ChatAttempt callOllamaWithFallback(Prompt basePrompt, List<ToolCallback> runToolCallbacks,
                                               ModelFallbackChain route, RunBudget budget,
                                               int recordedToolResults) {
        while (true) {
            Prompt attemptPrompt = new Prompt(basePrompt.getInstructions(),
                    buildChatOptions(route.current(), runToolCallbacks));
            budget.beforeModelCall();
            try {
                ChatResponse response = ModelCallTelemetry.call(telemetry, "ollama",
                        () -> modelCallRetry.call("Ollama-Chat", () -> chatModel.call(attemptPrompt)),
                        OllamaAiAdapter::usageOf);
                return new ChatAttempt(response, attemptPrompt);
            } catch (RuntimeException e) {
                if (!ModelQuotaDetector.isQuotaFailure(e) || !route.hasNext()) {
                    throw e;
                }
                String previous = route.current();
                String next = route.next();
                log.warn("Quota fuer Modell '{}' erschoepft; wechsle auf Fallback-Modell '{}' und verwende {} "
                        + "aufgezeichnete Tool-Ergebnis(se) weiter.", previous, next, recordedToolResults);
            }
        }
    }

    private ChatOptions buildChatOptions(String model, List<ToolCallback> runToolCallbacks) {
        ChatOptions defaultOptions = chatModel.getOptions();
        ToolCallingChatOptions.Builder<?> builder = defaultOptions instanceof ToolCallingChatOptions toolCallingOptions
                ? toolCallingOptions.mutate()
                : ToolCallingChatOptions.builder().model(defaultOptions.getModel());
        if (model != null && !model.isBlank()) {
            builder.model(model);
        }
        return builder.toolCallbacks(runToolCallbacks).build();
    }

    private record ChatAttempt(ChatResponse response, Prompt prompt) {
    }

    /**
     * Liest den vom Provider gemeldeten Verbrauch (Ollama: {@code prompt_eval_count}/{@code eval_count}).
     * Spring AI liefert ohne Angabe eine {@code EmptyUsage} mit 0-Werten.
     */
    private static TokenUsage usageOf(ChatResponse response) {
        Usage usage = response.getMetadata().getUsage();
        return new TokenUsage(usage.getPromptTokens(), usage.getCompletionTokens());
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
        conversation.add(taintTracker.tagAssistant(finalAnswer));

        chatMemory.clear(contextId);
        chatMemory.add(contextId, List.copyOf(conversation));
        log.info("Konversation für contextId '{}' mit {} Nachricht(en) gespeichert.", contextId, conversation.size());
    }

    private void recordToolInvocations(List<AssistantMessage.ToolCall> toolCalls, Map<String, String> resultsById,
                                       List<ToolInvocation> target, String sessionId, Set<String> availableToolNames) {
        for (AssistantMessage.ToolCall toolCall : toolCalls) {
            String result = resolveResult(toolCall, resultsById, availableToolNames);
            target.add(new ToolInvocation(toolCall.name(), toolCall.arguments(), result));
            log.info("Tool-Aufruf abgeschlossen: {}", toolCall.name());
            boolean available = availableToolNames.contains(toolCall.name());
            auditToolCall(toolCall.name(), available ? AuditOutcome.ALLOWED : AuditOutcome.BLOCKED, sessionId,
                    Map.of("reason", available ? "executed" : "policy_or_unknown"));
            // tool_result_persist (OpenClaw): beobachtet nach dem Ausführen eines Plugin-Tools.
            dispatchPluginHook("tool_result_persist", Map.of("tool", toolCall.name(), "arguments", toolCall.arguments(),
                    "result", result));
        }
    }

    private void auditToolCall(String toolName, AuditOutcome outcome, String sessionId,
                               Map<String, String> metadata) {
        if (auditService != null) {
            auditService.recordBestEffort(AuditEventTypes.TOOL_CALL, outcome, "agent", sessionId,
                    toolName, metadata);
        }
    }

    /**
     * Führt nur die angebotenen Werkzeuge aus und schreibt für alle übrigen Aufrufe eine
     * Fehlermeldung als Tool-Ergebnis in den Verlauf. Die Reihenfolge der Aufrufe bleibt erhalten.
     */
    private List<Message> executeAvailableToolCalls(Prompt prompt, ChatResponse response,
                                                    AssistantMessage assistantMessage,
                                                    Map<String, String> resultsById, Set<String> availableToolNames) {
        List<AssistantMessage.ToolCall> availableCalls = assistantMessage.getToolCalls().stream()
                .filter(toolCall -> availableToolNames.contains(toolCall.name()))
                .toList();
        if (!availableCalls.isEmpty()) {
            AssistantMessage availableMessage = AssistantMessage.builder()
                    .content(assistantMessage.getText())
                    .toolCalls(availableCalls)
                    .build();
            ChatResponse availableResponse = new ChatResponse(List.of(new Generation(availableMessage)),
                    response.getMetadata());
            collectToolResults(
                    toolCallingManager.executeToolCalls(prompt, availableResponse).conversationHistory(), resultsById);
        }

        List<ToolResponseMessage.ToolResponse> responses = assistantMessage.getToolCalls().stream()
                .map(toolCall -> new ToolResponseMessage.ToolResponse(toolCall.id(), toolCall.name(),
                        resolveResult(toolCall, resultsById, availableToolNames)))
                .toList();
        List<Message> instructions = new ArrayList<>(prompt.getInstructions());
        instructions.add(assistantMessage);
        instructions.add(ToolResponseMessage.builder().responses(responses).build());
        return List.copyOf(instructions);
    }

    /** Markiert Tool-Ergebnisse als untrusted Datenbloecke, bevor sie zurueck ans Modell gehen. */
    private static List<Message> wrapToolResults(List<Message> history, List<AssistantMessage.ToolCall> toolCalls,
                                                 PromptInjectionGuard guard) {
        if (!guard.isEnabled()) {
            return history;
        }
        Map<String, String> sourceById = new LinkedHashMap<>();
        for (AssistantMessage.ToolCall toolCall : toolCalls) {
            sourceById.put(toolCall.id(), "tool:" + toolCall.name());
        }
        List<Message> wrapped = new ArrayList<>(history.size());
        for (Message message : history) {
            if (message instanceof ToolResponseMessage toolResponseMessage) {
                List<ToolResponseMessage.ToolResponse> responses = toolResponseMessage.getResponses().stream()
                        .map(response -> new ToolResponseMessage.ToolResponse(response.id(), response.name(),
                                guard.wrapUntrusted(sourceById.getOrDefault(response.id(), "tool"),
                                        response.responseData())))
                        .toList();
                wrapped.add(ToolResponseMessage.builder().responses(responses).build());
            } else {
                wrapped.add(message);
            }
        }
        return wrapped;
    }

    private static void collectToolResults(List<Message> history, Map<String, String> target) {
        for (Message message : history) {
            if (message instanceof ToolResponseMessage toolResponseMessage) {
                for (ToolResponseMessage.ToolResponse toolResponse : toolResponseMessage.getResponses()) {
                    target.put(toolResponse.id(), toolResponse.responseData());
                }
            }
        }
    }

    /**
     * Ergebnis eines Aufrufs: der echte Tool-Text, "kein Ergebnis" für ein angebotenes Werkzeug
     * ohne Ergebnis und die Fehlermeldung für gesperrte oder unbekannte Werkzeuge.
     */
    private String resolveResult(AssistantMessage.ToolCall toolCall, Map<String, String> resultsById,
                                 Set<String> availableToolNames) {
        String result = resultsById.get(toolCall.id());
        if (result != null) {
            return result;
        }
        return availableToolNames.contains(toolCall.name()) ? "kein Ergebnis" : unavailableResponse(toolCall.name());
    }

    private static String unavailableResponse(String toolName) {
        return UNAVAILABLE_TOOL_RESPONSE.formatted(toolName);
    }

    /** Dispatcht einen Plugin-Hook, falls eine Plugin-Runtime verfügbar ist (No-op sonst). */
    private void dispatchPluginHook(String event, Map<String, Object> ctx) {
        NodeSidecarPluginRuntime runtime = nodeSidecarPluginRuntimeProvider.getIfAvailable();
        if (runtime != null) {
            runtime.dispatch(event, ctx);
        }
    }

}
