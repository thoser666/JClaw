package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.AiFallbackProperties;
import biz.brumm.config.OpenAiProperties;
import biz.brumm.config.RunBudgetProperties;
import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.CompactionResult;
import biz.brumm.domain.model.HookResult;
import biz.brumm.domain.model.RunBudget;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.model.ToolInvocation;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.HookCallback;
import biz.brumm.domain.port.out.TelemetryPort;
import biz.brumm.domain.port.out.ToolPolicy;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.CallerContextHolder;
import biz.brumm.domain.service.CompactionService;
import biz.brumm.domain.service.MemoryVaultService;
import biz.brumm.domain.service.PromptInjectionGuard;
import biz.brumm.domain.service.RunBudgetContext;
import biz.brumm.domain.service.RunBudgetExceededException;
import biz.brumm.domain.service.TaintContext;
import biz.brumm.domain.service.TaintTracker;
import biz.brumm.domain.service.ToolApprovalService;
import biz.brumm.infrastructure.mcp.McpToolRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OpenAI-kompatibler Provider-Adapter (P4-04): spricht eine OpenAI-kompatible
 * Chat-Completions-API (OpenAI, Azure, Ollama-/v1, vLLM, ...) über java.net.http
 * an und implementiert den Agent-Loop inkl. Tool-Calls.
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "jclaw.ai", name = "provider", havingValue = "openai")
public class OpenAiCompatibleAiAdapter implements AiProviderPort {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleAiAdapter.class);

    /** Antwort an den Nutzer, wenn ein {@code before_tool_call}-Hook das Werkzeug sperrt. */
    private static final String BLOCKED_BY_HOOK = "Tool-Aufruf blockiert durch Hook.";
    private static final List<String> WEB_TOOL_NAMES = List.of("web_fetch", "web_search");

    private final OpenAiProperties properties;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;
    private final List<ToolCallback> toolCallbacks;
    private final ChatMemory chatMemory;
    private final HookCallback hookCallback;
    private final CompactionService compactionService;
    private final MemoryVaultService memoryVaultService;
    private final ObjectProvider<McpToolRegistry> mcpToolRegistryProvider;
    private final ObjectProvider<org.springframework.ai.chat.model.ChatModel> chatModelProvider;
    private final ModelCallRetry modelCallRetry;
    private final PromptInjectionGuard promptInjectionGuard;
    private final AuditService auditService;
    private final RunBudgetProperties runBudgetProperties;
    private final TelemetryPort telemetry;
    private final AiFallbackProperties aiFallbackProperties;
    private final TaintTracker taintTracker;
    private final ToolApprovalService approvalService;
    private final McpToolRegistry mcpRegistry;
    private final List<String> mcpToolNames;
    private final Set<String> mcpReadOnlyNames;
    /** Letzte gemessene Prompt-Größe je Konversation (aus {@code usage.prompt_tokens}). */
    private final Map<String, Integer> measuredPromptSizes = new ConcurrentHashMap<>();

    public OpenAiCompatibleAiAdapter(OpenAiProperties properties, List<AgentTool> tools,
                                     org.springframework.beans.factory.ObjectProvider<McpToolRegistry> mcpToolRegistry,
                                     ChatMemory chatMemory, ToolPolicy toolPolicy,
                                     org.springframework.beans.factory.ObjectProvider<HookCallback> hookCallbackProvider,
                                     org.springframework.beans.factory.ObjectProvider<CompactionService> compactionServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<org.springframework.ai.chat.model.ChatModel> chatModelProvider,
                                     ModelCallRetry modelCallRetry) {
        this(properties, tools, mcpToolRegistry, chatMemory, toolPolicy, hookCallbackProvider,
                compactionServiceProvider, memoryVaultServiceProvider, chatModelProvider, modelCallRetry,
                null, null);
    }

    public OpenAiCompatibleAiAdapter(OpenAiProperties properties, List<AgentTool> tools,
                                     org.springframework.beans.factory.ObjectProvider<McpToolRegistry> mcpToolRegistry,
                                     ChatMemory chatMemory, ToolPolicy toolPolicy,
                                     org.springframework.beans.factory.ObjectProvider<HookCallback> hookCallbackProvider,
                                     org.springframework.beans.factory.ObjectProvider<CompactionService> compactionServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<org.springframework.ai.chat.model.ChatModel> chatModelProvider,
                                     ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard) {
        this(properties, tools, mcpToolRegistry, chatMemory, toolPolicy, hookCallbackProvider,
                compactionServiceProvider, memoryVaultServiceProvider, chatModelProvider, modelCallRetry,
                promptInjectionGuard, null);
    }

    @SuppressWarnings({"deprecation", "java:S1874"})
    public OpenAiCompatibleAiAdapter(OpenAiProperties properties, List<AgentTool> tools,
                                     org.springframework.beans.factory.ObjectProvider<McpToolRegistry> mcpToolRegistry,
                                     ChatMemory chatMemory, ToolPolicy toolPolicy,
                                     org.springframework.beans.factory.ObjectProvider<HookCallback> hookCallbackProvider,
                                     org.springframework.beans.factory.ObjectProvider<CompactionService> compactionServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<org.springframework.ai.chat.model.ChatModel> chatModelProvider,
                                     ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                                     AuditService auditService) {
        this(properties, tools, mcpToolRegistry, chatMemory, toolPolicy, hookCallbackProvider,
                compactionServiceProvider, memoryVaultServiceProvider, chatModelProvider, modelCallRetry,
                promptInjectionGuard, auditService, RunBudgetProperties.defaults());
    }

    @SuppressWarnings({"deprecation", "java:S1874"})
    public OpenAiCompatibleAiAdapter(OpenAiProperties properties, List<AgentTool> tools,
                                     org.springframework.beans.factory.ObjectProvider<McpToolRegistry> mcpToolRegistry,
                                     ChatMemory chatMemory, ToolPolicy toolPolicy,
                                     org.springframework.beans.factory.ObjectProvider<HookCallback> hookCallbackProvider,
                                     org.springframework.beans.factory.ObjectProvider<CompactionService> compactionServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<org.springframework.ai.chat.model.ChatModel> chatModelProvider,
                                     ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                                     AuditService auditService, RunBudgetProperties runBudgetProperties) {
        this(properties, tools, mcpToolRegistry, chatMemory, toolPolicy, hookCallbackProvider,
                compactionServiceProvider, memoryVaultServiceProvider, chatModelProvider, modelCallRetry,
                promptInjectionGuard, auditService, runBudgetProperties, TelemetryPort.noop(),
                AiFallbackProperties.defaults(), null, null);
    }

    @SuppressWarnings({"deprecation", "java:S1874"})
    public OpenAiCompatibleAiAdapter(OpenAiProperties properties, List<AgentTool> tools,
                                     org.springframework.beans.factory.ObjectProvider<McpToolRegistry> mcpToolRegistry,
                                     ChatMemory chatMemory, ToolPolicy toolPolicy,
                                     org.springframework.beans.factory.ObjectProvider<HookCallback> hookCallbackProvider,
                                     org.springframework.beans.factory.ObjectProvider<CompactionService> compactionServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<org.springframework.ai.chat.model.ChatModel> chatModelProvider,
                                     ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                                     AuditService auditService, AiFallbackProperties aiFallbackProperties) {
        this(properties, tools, mcpToolRegistry, chatMemory, toolPolicy, hookCallbackProvider,
                compactionServiceProvider, memoryVaultServiceProvider, chatModelProvider, modelCallRetry,
                promptInjectionGuard, auditService, RunBudgetProperties.defaults(), TelemetryPort.noop(),
                aiFallbackProperties, null, null);
    }

    public OpenAiCompatibleAiAdapter(OpenAiProperties properties, List<AgentTool> tools,
                                     org.springframework.beans.factory.ObjectProvider<McpToolRegistry> mcpToolRegistry,
                                     ChatMemory chatMemory, ToolPolicy toolPolicy,
                                     org.springframework.beans.factory.ObjectProvider<HookCallback> hookCallbackProvider,
                                     org.springframework.beans.factory.ObjectProvider<CompactionService> compactionServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<org.springframework.ai.chat.model.ChatModel> chatModelProvider,
                                     ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                                     AuditService auditService, AiFallbackProperties aiFallbackProperties,
                                     TaintTracker taintTracker) {
        this(properties, tools, mcpToolRegistry, chatMemory, toolPolicy, hookCallbackProvider,
                compactionServiceProvider, memoryVaultServiceProvider, chatModelProvider, modelCallRetry,
                promptInjectionGuard, auditService, RunBudgetProperties.defaults(), TelemetryPort.noop(),
                aiFallbackProperties, taintTracker, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    @SuppressWarnings({"deprecation", "java:S1874"})
    public OpenAiCompatibleAiAdapter(OpenAiProperties properties, List<AgentTool> tools,
                                     org.springframework.beans.factory.ObjectProvider<McpToolRegistry> mcpToolRegistry,
                                     ChatMemory chatMemory, ToolPolicy toolPolicy,
                                     org.springframework.beans.factory.ObjectProvider<HookCallback> hookCallbackProvider,
                                     org.springframework.beans.factory.ObjectProvider<CompactionService> compactionServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<MemoryVaultService> memoryVaultServiceProvider,
                                     org.springframework.beans.factory.ObjectProvider<org.springframework.ai.chat.model.ChatModel> chatModelProvider,
                                     ModelCallRetry modelCallRetry, PromptInjectionGuard promptInjectionGuard,
                                     AuditService auditService, RunBudgetProperties runBudgetProperties,
                                     TelemetryPort telemetry, AiFallbackProperties aiFallbackProperties,
                                     TaintTracker taintTracker, ToolApprovalService approvalService) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
        this.mapper = new ObjectMapper();
        this.chatMemory = chatMemory;
        this.hookCallback = hookCallbackProvider.getIfAvailable();
        this.compactionService = compactionServiceProvider.getIfAvailable();
        this.memoryVaultService = memoryVaultServiceProvider.getIfAvailable();
        this.mcpToolRegistryProvider = mcpToolRegistry;
        this.chatModelProvider = chatModelProvider;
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
                .toList();
        this.toolCallbacks = filterByPolicy(callbacks, toolPolicy).stream()
                .map(callback -> (ToolCallback) new BudgetedToolCallback(callback, this.telemetry,
                        this.approvalService, this.mcpReadOnlyNames.contains(callback.getToolDefinition().name())))
                .toList();
    }

    private List<ToolCallback> filterByPolicy(List<ToolCallback> callbacks, ToolPolicy toolPolicy) {
        return callbacks.stream()
                .filter(c -> toolPolicy.isToolEnabled(c.getToolDefinition().name()))
                .toList();
    }

    @Override
    @SuppressWarnings("java:S1141")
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
                return new AgentResponse(promptInjectionGuard.blockMessage(promptCheck),
                        java.time.Instant.now(), List.of(), 0, command.contextId(), TokenUsage.NONE);
            }
        }
        boolean hasContext = command.contextId() != null && !command.contextId().isBlank();
        int measuredPromptTokens = hasContext
                ? measuredPromptSizes.getOrDefault(command.contextId(), 0)
                : 0;
        List<Map<String, Object>> messages = new ArrayList<>();
        String effectiveSystemPrompt = promptInjectionGuard == null
                ? systemPrompt : promptInjectionGuard.augmentSystemPrompt(systemPrompt);
        messages.add(Map.of("role", "system", "content", effectiveSystemPrompt));
        if (hasContext) {
            List<Message> history = chatMemory.get(command.contextId());
            taintTracker.restoreFromHistory(history, mcpToolNames);
            if (compactionService != null && compactionService.isCompactionNeeded(history, measuredPromptTokens)) {
                if (memoryVaultService != null) {
                    memoryVaultService.syncConversation(command.contextId());
                }
                budget.beforeModelCall();
                List<Message> historyToCompact = history;
                CompactionResult result = ModelCallTelemetry.call(telemetry, "openai",
                        () -> modelCallRetry.call("Compaction", () -> compactionService.compact(historyToCompact)),
                        compaction -> TokenUsage.NONE);
                budget.afterModelCall(0);
                history = result.compactedMessages().stream()
                        .map(t -> (Message) new UserMessage(t)).toList();
            }
            for (Message m : history) {
                messages.add(Map.of("role", roleOf(m), "content", Objects.requireNonNullElse(m.getText(), "")));
            }
        }
        messages.add(Map.of("role", "user", "content", command.prompt()));

        // Rechte des Aufrufers (P4-31): nur freigegebene Werkzeuge werden dem Modell angeboten.
        List<ToolCallback> policyCallbacks = toolCallbacks.stream()
                .filter(callback -> caller.allowsTool(callback.getToolDefinition().name()))
                .toList();
        List<ToolCallback> runToolCallbacks = policyCallbacks.stream()
                .filter(callback -> isAllowedByConsent(callback.getToolDefinition().name()))
                .toList();
        ModelFallbackChain route = ModelFallbackChain.create(properties.model(), aiFallbackProperties);

        List<ToolInvocation> invocations = new ArrayList<>();
        int iterations = 0;
        TokenUsage usage = TokenUsage.NONE;
        String finalContent = "";
        for (int i = 0; i < maxIterations; i++) {
            iterations++;
            try {
                ObjectNode req = mapper.createObjectNode();
                ArrayNode msgs = req.putArray("messages");
                for (Map<String, Object> m : messages) {
                    ObjectNode mn = msgs.addObject();
                    mn.put("role", (String) m.get("role"));
                    Object c = m.get("content");
                    if (c != null) mn.put("content", c.toString());
                    // tool_calls liegt nach convertValue als Liste/Map vor, nicht als JsonNode:
                    // ein direkter Cast warf eine ClassCastException und brach jede Tool-Runde ab.
                    if (m.containsKey("tool_calls")) mn.set("tool_calls", mapper.valueToTree(m.get("tool_calls")));
                    if (m.containsKey("tool_call_id")) mn.put("tool_call_id", (String) m.get("tool_call_id"));
                }
                if (!runToolCallbacks.isEmpty()) {
                    ArrayNode tools = req.putArray("tools");
                    for (ToolCallback cb : runToolCallbacks) {
                        ToolDefinition td = cb.getToolDefinition();
                        ObjectNode t = tools.addObject();
                        t.put("type", "function");
                        ObjectNode fn = t.putObject("function");
                        fn.put("name", td.name());
                        fn.put("description", td.description());
                        try {
                            fn.set("parameters", mapper.readTree(td.inputSchema()));
                        } catch (Exception e) {
                            fn.putObject("parameters");
                        }
                    }
                    req.put("tool_choice", "auto");
                }

                // Kurze Aussetzer wiederholt ModelCallRetry; bei erschoepfter Quota wechselt
                // der Lauf auf das naechste kompatible Modell und behaelt alle Tool-Ergebnisse.
                OpenAiModelResult modelResult = callOpenAiWithFallback(
                        req, route, budget, invocations.size());
                JsonNode root = modelResult.root();
                TokenUsage callUsage = modelResult.usage();
                usage = usage.plus(callUsage);
                budget.afterModelCall(callUsage.totalTokens());
                JsonNode choice = root.path("choices").get(0);
                JsonNode msg = choice.path("message");
                String content = msg.path("content").asText(null);
                JsonNode toolCalls = msg.path("tool_calls");
                if (toolCalls.isArray() && toolCalls.size() > 0) {
                    // assistant message with tool_calls
                    ObjectNode am = mapper.createObjectNode();
                    am.put("role", "assistant");
                    if (content != null) am.put("content", content); else am.putNull("content");
                    ArrayNode tcs = am.putArray("tool_calls");
                    List<String> toolNames = new ArrayList<>();
                    List<String> toolArgs = new ArrayList<>();
                    List<String> toolIds = new ArrayList<>();
                    for (JsonNode tc : toolCalls) {
                        tcs.add(tc);
                        toolIds.add(tc.path("id").asText());
                        toolNames.add(tc.path("function").path("name").asText());
                        toolArgs.add(tc.path("function").path("arguments").asText("{}"));
                    }
                    messages.add(mapper.convertValue(am, Map.class));
                    // before_tool_call: blockiert ein Hook einen Aufruf, läuft kein Werkzeug
                    // dieses Batches — wie im Ollama-Adapter endet der Lauf mit einer Antwort.
                    if (hookCallback != null && isBlockedByHook(toolNames, toolArgs, command.contextId())) {
                        finalContent = BLOCKED_BY_HOOK;
                        break;
                    }
                    // execute tools
                    boolean blockedByInjection = false;
                    for (int j = 0; j < toolNames.size(); j++) {
                        String tname = toolNames.get(j);
                        String targs = toolArgs.get(j);
                        String tid = toolIds.get(j);
                        String result = executeTool(tname, targs, policyCallbacks);
                        markToolTaint(tname, targs, result, runToolCallbacks);
                        invocations.add(new ToolInvocation(tname, targs, result));
                        boolean available = isAvailableTool(tname, runToolCallbacks);
                        if (auditService != null) {
                            auditService.recordBestEffort(AuditEventTypes.TOOL_CALL,
                                    available ? AuditOutcome.ALLOWED : AuditOutcome.BLOCKED,
                                    "agent", command.contextId(), tname,
                                    Map.of("reason", available ? "executed" : "policy_or_unknown"));
                        }
                        // Prompt-Injection-Schutz: Befund blockiert vor dem naechsten Modellaufruf.
                        if (promptInjectionGuard != null) {
                            PromptInjectionGuard.CheckResult toolCheck =
                                    promptInjectionGuard.check("tool:" + tname, result);
                            if (toolCheck.blocked()) {
                                log.warn("Prompt-Injection-Schutz blockiert naechste Iteration nach Tool-Ergebnis.");
                                finalContent = promptInjectionGuard.blockMessage(toolCheck);
                                blockedByInjection = true;
                                break;
                            }
                        }
                        if (hookCallback != null) {
                            hookCallback.afterToolCall(tname, result);
                        }
                        String modelContent = promptInjectionGuard == null
                                ? result : promptInjectionGuard.wrapUntrusted("tool:" + tname, result);
                        Map<String, Object> tm = new java.util.LinkedHashMap<>();
                        tm.put("role", "tool");
                        tm.put("tool_call_id", tid);
                        tm.put("content", modelContent);
                        messages.add(tm);
                    }
                    if (blockedByInjection) {
                        break;
                    }
                    budget.afterToolCall();
                    continue;
                }
                finalContent = content == null ? "" : content;
                break;
            } catch (RunBudgetExceededException e) {
                throw e;
            } catch (Exception e) {
                log.error("OpenAI-Adapter Fehler: {}", e.getClass().getSimpleName());
                finalContent = "Fehler: " + e.getMessage();
                break;
            }
        }
        if (hasContext) {
            chatMemory.add(command.contextId(), new UserMessage(command.prompt()));
            if (!finalContent.isBlank()) {
                org.springframework.ai.chat.messages.AssistantMessage storedAnswer = taintTracker.tagAssistant(
                        new org.springframework.ai.chat.messages.AssistantMessage(finalContent));
                chatMemory.add(command.contextId(), storedAnswer);
            }
            if (usage.promptTokens() > 0) {
                measuredPromptSizes.put(command.contextId(), usage.promptTokens());
            }
        }
        if (!usage.isEmpty()) {
            log.info("Token-Verbrauch nach {} Iteration(en): prompt={}, completion={}, gesamt={}.",
                    iterations, usage.promptTokens(), usage.completionTokens(), usage.totalTokens());
        }
        return new AgentResponse(finalContent, java.time.Instant.now(), invocations, iterations, command.contextId(),
                usage);
        } finally {
            if (taintScope != null) {
                taintScope.close();
            }
            callerScope.close();
            scope.close();
        }
    }

    /** Markiert den Lauf nach nicht-leeren Ergebnissen von Web- oder MCP-Tools als tainted. */
    private void markToolTaint(String toolName, String arguments, String result,
                               List<ToolCallback> availableCallbacks) {
        if (!taintTracker.isEnabled() || result == null || result.isBlank()
                || !isAvailableTool(toolName, availableCallbacks)) {
            return;
        }
        if (WEB_TOOL_NAMES.contains(toolName)) {
            taintTracker.markWebResult(toolName, arguments);
        } else if (mcpToolNames.contains(toolName) && isAllowedByConsent(toolName)) {
            taintTracker.markMcpResult(toolName);
        }
    }

    private boolean isAllowedByConsent(String toolName) {
        return mcpRegistry == null || mcpRegistry.isToolAllowedByConsent(toolName);
    }

    private OpenAiModelResult callOpenAiWithFallback(ObjectNode req, ModelFallbackChain route,
                                                     RunBudget budget, int recordedToolResults) {
        while (true) {
            req.put("model", route.current());
            String requestBody = mapper.writeValueAsString(req);
            budget.beforeModelCall();
            try {
                return requestOpenAiModel(requestBody);
            } catch (ModelQuotaExceededException e) {
                if (!route.hasNext()) {
                    throw e;
                }
                String previous = route.current();
                String next = route.next();
                log.warn("Quota fuer Modell '{}' erschoepft; wechsle auf Fallback-Modell '{}' und verwende {} "
                        + "aufgezeichnete Tool-Ergebnis(se) weiter.", previous, next, recordedToolResults);
            }
        }
    }

    private OpenAiModelResult requestOpenAiModel(String requestBody) {
        return ModelCallTelemetry.call(telemetry, "openai",
                () -> {
                    HttpResponse<String> response = modelCallRetry.call("OpenAI-Chat",
                            () -> send(requestBody));
                    JsonNode parsed = mapper.readTree(response.body());
                    return new OpenAiModelResult(parsed, parseUsage(parsed));
                },
                OpenAiModelResult::usage);
    }

    private static TokenUsage parseUsage(JsonNode root) {
        JsonNode usageNode = root.path("usage");
        if (!usageNode.isObject()) {
            return TokenUsage.NONE;
        }
        return new TokenUsage(usageNode.path("prompt_tokens").asInt(0),
                usageNode.path("completion_tokens").asInt(0));
    }

    private record OpenAiModelResult(JsonNode root, TokenUsage usage) {
    }

    /** Führt {@code before_tool_call} für den ganzen Batch aus; true, sobald ein Hook blockiert. */
    private boolean isBlockedByHook(List<String> toolNames, List<String> toolArgs, String sessionId) {
        for (int i = 0; i < toolNames.size(); i++) {
            HookResult result = hookCallback.beforeToolCall(toolNames.get(i), toolArgs.get(i));
            if (!result.allowed()) {
                log.info("Tool-Aufruf '{}' blockiert durch Hook '{}': {}", toolNames.get(i),
                        result.hookName(), result.output());
                if (auditService != null) {
                    auditService.recordBestEffort(AuditEventTypes.TOOL_CALL, AuditOutcome.BLOCKED,
                            "agent", sessionId, toolNames.get(i),
                            Map.of("reason", "hook", "hook",
                                    result.hookName() == null ? "" : result.hookName()));
                }
                return true;
            }
        }
        return false;
    }

    private boolean isAvailableTool(String name, List<ToolCallback> availableCallbacks) {
        for (ToolCallback cb : availableCallbacks) {
            if (cb.getToolDefinition().name().equals(name)) {
                return true;
            }
        }
        return false;
    }

    private HttpResponse<String> send(String body) throws IOException, InterruptedException {
        RunBudget budget = RunBudgetContext.current();
        Duration timeout = Duration.ofSeconds(120);
        if (budget != null) {
            budget.checkDuration();
            long remaining = budget.remainingDurationNanos();
            if (remaining != Long.MAX_VALUE) {
                if (remaining <= 0) {
                    budget.timeLimitExceeded();
                }
                Duration remainingTimeout = Duration.ofNanos(remaining);
                if (remainingTimeout.compareTo(timeout) < 0) {
                    timeout = remainingTimeout;
                }
            }
        }
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(properties.baseUrl() + "/v1/chat/completions"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + properties.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .timeout(timeout)
                .build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                if (ModelQuotaDetector.isQuotaResponse(response.statusCode(), response.body())) {
                    throw new ModelQuotaExceededException("OpenAI Quota erschoepft (HTTP "
                            + response.statusCode() + "): " + response.body());
                }
                boolean retryable = response.statusCode() == 429 || response.statusCode() >= 500;
                throw new ModelCallException("OpenAI HTTP " + response.statusCode() + ": " + response.body(),
                        retryable);
            }
            return response;
        } catch (IOException e) {
            if (budget != null) {
                budget.checkDuration();
            }
            throw e;
        }
    }

    private String executeTool(String name, String args, List<ToolCallback> availableCallbacks) {
        for (ToolCallback cb : availableCallbacks) {
            if (cb.getToolDefinition().name().equals(name)) {
                try {
                    return cb.call(args);
                } catch (RunBudgetExceededException e) {
                    throw e;
                } catch (Exception e) {
                    return "Fehler: " + e.getMessage();
                }
            }
        }
        return "Unbekanntes Tool: " + name;
    }

    private String roleOf(Message m) {
        if (m instanceof SystemMessage) return "system";
        if (m instanceof org.springframework.ai.chat.messages.AssistantMessage) return "assistant";
        if (m instanceof org.springframework.ai.chat.messages.ToolResponseMessage) return "tool";
        return "user";
    }
}