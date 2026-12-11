package biz.brumm.eval;

import biz.brumm.config.CompactionProperties;
import biz.brumm.config.ToolPolicyProperties;
import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.model.HookContext;
import biz.brumm.domain.model.HookResult;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.HookCallback;
import biz.brumm.domain.port.out.ToolPolicy;
import biz.brumm.domain.service.CompactionService;
import biz.brumm.infrastructure.adapter.out.ai.DefaultToolPolicy;
import biz.brumm.infrastructure.adapter.out.ai.LlmCompactionService;
import biz.brumm.infrastructure.adapter.out.ai.OllamaAiAdapter;
import biz.brumm.infrastructure.adapter.out.ai.tool.DateTimeTool;
import biz.brumm.infrastructure.adapter.out.ai.tool.SpawnAgentTool;
import biz.brumm.infrastructure.mcp.McpToolRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Eval-Suite für den Agenten-Kern: ein skriptbares Modell spielt feste Antworten ab, die
 * echten Werkzeuge und der echte {@link DefaultToolCallingManager} führen die Tool-Aufrufe
 * aus. Die Szenarien prüfen Verhalten über mehrere Runden — Tool-Loop, Tool-Policy,
 * Tool-Hook, Compaction und die Tiefenbegrenzung von Sub-Agenten.
 */
class AgentEvalScenariosTest {

    private static final String SYSTEM_PROMPT = "Du bist JClaw (Eval).";

    private static final ToolCallingManager TOOL_CALLING_MANAGER = DefaultToolCallingManager.builder().build();

    // --- Tool-Loop -------------------------------------------------------------------

    @Test
    void toolLoopSendsToolResultBackToModelUntilFinalAnswer() {
        EvalProbeTool probe = new EvalProbeTool();
        ScriptedChatModel model = ScriptedChatModel.of(
                ScriptedChatModel.toolCall(EvalProbeTool.NAME, "{\"value\":\"eins\"}"),
                ScriptedChatModel.toolCall("getCurrentDateTime", "{}"),
                ScriptedChatModel.answer("Fertig nach zwei Werkzeugen."));

        OllamaAiAdapter adapter = adapter(model, List.of(probe, new DateTimeTool()));

        AgentResponse response = adapter.execute(new AgentCommand("Prüfe zwei Werkzeuge", null), SYSTEM_PROMPT, 5);

        assertThat(response.content()).isEqualTo("Fertig nach zwei Werkzeugen.");
        assertThat(response.iterations()).isEqualTo(3);
        assertThat(response.toolInvocations()).hasSize(2);
        assertThat(response.toolInvocations().get(0).name()).isEqualTo(EvalProbeTool.NAME);
        assertThat(unquote(response.toolInvocations().get(0).result())).isEqualTo("probe:eins");
        assertThat(response.toolInvocations().get(1).name()).isEqualTo("getCurrentDateTime");
        assertThat(unquote(response.toolInvocations().get(1).result())).matches("\\d{4}-\\d{2}-\\d{2}T.*");
        assertThat(probe.calls()).isEqualTo(1);
        assertThat(probe.inputs()).containsExactly("eins");

        // Der zweite Modellaufruf muss das echte Tool-Ergebnis enthalten.
        assertThat(toolResults(model.prompt(1))).containsExactly("probe:eins");

        // Der dritte Aufruf enthält beide Tool-Ergebnisse und den bisherigen Verlauf.
        assertThat(toolResults(model.prompt(2))).hasSize(2);
        assertThat(toolResults(model.prompt(2)).get(0)).isEqualTo("probe:eins");
        assertThat(toolResults(model.prompt(2)).get(1)).matches("\\d{4}-\\d{2}-\\d{2}T.*");
        assertThat(ScriptedChatModel.texts(model.prompt(2))).contains("Prüfe zwei Werkzeuge");
    }

    // --- Tool-Policy -----------------------------------------------------------------

    @Test
    void policyDeniedToolIsNotOfferedToTheModel() {
        ScriptedChatModel model = ScriptedChatModel.of(ScriptedChatModel.answer("ok"));
        ToolPolicy allowProbeOnly = new DefaultToolPolicy(
                new ToolPolicyProperties(List.of(EvalProbeTool.NAME), List.of()));

        OllamaAiAdapter adapter = adapter(model, List.of(new EvalProbeTool(), new DateTimeTool()), allowProbeOnly);
        adapter.execute(new AgentCommand("Nur Probe erlaubt", null), SYSTEM_PROMPT, 5);

        assertThat(offeredToolNames(model.prompt(0))).containsExactly(EvalProbeTool.NAME);
    }

    /**
     * Ein per Policy gesperrtes Werkzeug ist dem Modell nicht angeboten. Verlangt das Modell es
     * trotzdem, wird der Aufruf abgewiesen: das Modell bekommt eine Fehlermeldung als
     * Tool-Ergebnis und beendet den Lauf mit einer normalen Antwort.
     */
    @Test
    void policyDeniedToolCallReturnsToolErrorAndRunEndsCleanly() {
        EvalProbeTool probe = new EvalProbeTool();
        ScriptedChatModel model = ScriptedChatModel.of(
                ScriptedChatModel.toolCall("getCurrentDateTime", "{}"),
                ScriptedChatModel.answer("Ich kann die Uhrzeit nicht abrufen."));
        ToolPolicy allowProbeOnly = new DefaultToolPolicy(
                new ToolPolicyProperties(List.of(EvalProbeTool.NAME), List.of()));

        OllamaAiAdapter adapter = adapter(model, List.of(probe, new DateTimeTool()), allowProbeOnly);
        AgentResponse response = adapter.execute(new AgentCommand("Wie spät?", null), SYSTEM_PROMPT, 5);

        assertThat(response.content()).isEqualTo("Ich kann die Uhrzeit nicht abrufen.");
        assertThat(response.iterations()).isEqualTo(2);
        assertThat(response.toolInvocations()).singleElement()
                .satisfies(invocation -> {
                    assertThat(invocation.name()).isEqualTo("getCurrentDateTime");
                    assertThat(unquote(invocation.result())).contains("nicht verfügbar");
                });
        assertThat(probe.calls()).isZero();
        assertThat(model.callCount()).isEqualTo(2);
        // Das Modell sieht die Fehlermeldung als Tool-Ergebnis im zweiten Prompt.
        assertThat(toolResults(model.prompt(1))).singleElement().asString().contains("nicht verfügbar");
    }

    /**
     * Mischfall: erlaubtes und gesperrtes Werkzeug in einer Antwort. Das erlaubte läuft, das
     * gesperrte bekommt eine Fehlermeldung — beide Ergebnisse stehen in Aufruf-Reihenfolge.
     */
    @Test
    void mixedToolBatchExecutesAllowedToolAndReportsDeniedOne() {
        EvalProbeTool probe = new EvalProbeTool();
        ScriptedChatModel model = ScriptedChatModel.of(
                ScriptedChatModel.toolCalls(
                        ScriptedChatModel.call(EvalProbeTool.NAME, "{\"value\":\"eins\"}"),
                        ScriptedChatModel.call("getCurrentDateTime", "{}")),
                ScriptedChatModel.answer("Teilweise erledigt."));
        ToolPolicy allowProbeOnly = new DefaultToolPolicy(
                new ToolPolicyProperties(List.of(EvalProbeTool.NAME), List.of()));

        OllamaAiAdapter adapter = adapter(model, List.of(probe, new DateTimeTool()), allowProbeOnly);
        AgentResponse response = adapter.execute(new AgentCommand("Beides bitte", null), SYSTEM_PROMPT, 5);

        assertThat(response.content()).isEqualTo("Teilweise erledigt.");
        assertThat(response.iterations()).isEqualTo(2);
        assertThat(probe.calls()).isEqualTo(1);
        assertThat(response.toolInvocations()).hasSize(2);
        assertThat(unquote(response.toolInvocations().get(0).result())).isEqualTo("probe:eins");
        assertThat(unquote(response.toolInvocations().get(1).result())).contains("nicht verfügbar");
        assertThat(toolResults(model.prompt(1))).hasSize(2);
        assertThat(toolResults(model.prompt(1)).get(0)).isEqualTo("probe:eins");
        assertThat(toolResults(model.prompt(1)).get(1)).contains("nicht verfügbar");
    }

    // --- Tool-Hook -------------------------------------------------------------------

    @Test
    void hookBlockStopsToolExecutionBeforeTheToolRuns() {
        EvalProbeTool probe = new EvalProbeTool();
        ScriptedChatModel model = ScriptedChatModel.of(
                ScriptedChatModel.toolCall(EvalProbeTool.NAME, "{\"value\":\"gesperrt\"}"));
        HookCallback blockingHook = new HookCallback() {
            @Override
            public List<HookResult> executeStage(String stage, HookContext context) {
                return List.of();
            }

            @Override
            public HookResult beforeToolCall(String toolName, String toolArgs) {
                return EvalProbeTool.NAME.equals(toolName)
                        ? HookResult.block("eval-guard", "Probe ist gesperrt")
                        : HookResult.proceed("eval-guard");
            }

            @Override
            public void afterToolCall(String toolName, String result) {
                // nichts zu tun
            }
        };

        OllamaAiAdapter adapter = adapter(model, List.of(probe), name -> true, blockingHook, null, newMemory());
        AgentResponse response = adapter.execute(new AgentCommand("Probe bitte", null), SYSTEM_PROMPT, 5);

        assertThat(response.content()).isEqualTo("Tool-Aufruf blockiert durch Hook.");
        assertThat(response.iterations()).isEqualTo(1);
        assertThat(response.toolInvocations()).isEmpty();
        assertThat(probe.calls()).isZero();
        assertThat(model.callCount()).isEqualTo(1);
    }

    // --- Compaction ------------------------------------------------------------------

    @Test
    void compactionSummarisesHistoryBeforeTheModelSeesIt() {
        ScriptedChatModel model = ScriptedChatModel.of(
                ScriptedChatModel.answer("Kurzfassung: a, b und c besprochen."),
                ScriptedChatModel.answer("Antwort nach Compaction."));
        CompactionProperties properties = new CompactionProperties(true, 2, 1, "Fasse kurz zusammen.", 0);
        CompactionService compaction = new LlmCompactionService(model, properties);

        ChatMemory memory = newMemory();
        memory.add("ctx-1", List.of(
                new UserMessage("a"), new UserMessage("b"),
                new UserMessage("c"), new UserMessage("d")));

        OllamaAiAdapter adapter = adapter(model, List.of(), name -> true, null, compaction, memory);
        AgentResponse response = adapter.execute(new AgentCommand("neue Frage", "ctx-1"), SYSTEM_PROMPT, 5);

        // 1. Aufruf: Zusammenfassung der alten Nachrichten.
        assertThat(ScriptedChatModel.texts(model.prompt(0)).get(0)).isEqualTo("Fasse kurz zusammen.");
        assertThat(ScriptedChatModel.texts(model.prompt(0)).get(1))
                .contains("a").contains("b").contains("c").doesNotContain("d");

        // 2. Aufruf: System-Prompt, Zusammenfassung, letzte Nachricht, neue Frage.
        assertThat(ScriptedChatModel.texts(model.prompt(1))).containsExactly(
                SYSTEM_PROMPT,
                "[Zusammenfassung früherer Konversation]\nKurzfassung: a, b und c besprochen.",
                "d",
                "neue Frage");

        assertThat(response.content()).isEqualTo("Antwort nach Compaction.");
        // Der komprimierte Verlauf ersetzt die alten Nachrichten im Gedächtnis.
        assertThat(memory.get("ctx-1")).extracting(Message::getText).containsExactly(
                "[Zusammenfassung früherer Konversation]\nKurzfassung: a, b und c besprochen.",
                "d",
                "neue Frage",
                "Antwort nach Compaction.");
    }

    @Test
    void compactionUsesMeasuredTokensInsteadOfMessageCount() {
        ScriptedChatModel model = ScriptedChatModel.of(
                ScriptedChatModel.answer("Antwort eins", 9000, 50),
                ScriptedChatModel.answer("Zusammenfassung der alten Runde."),
                ScriptedChatModel.answer("Antwort zwei", 250, 20));
        // Nachrichten-Schwelle 20 ist weit weg, Token-Schwelle 8000 wird in Turn 1 gemessen.
        CompactionProperties properties = new CompactionProperties(true, 20, 1, "Fasse kurz zusammen.", 8000);
        CompactionService compaction = new LlmCompactionService(model, properties);
        ChatMemory memory = newMemory();
        OllamaAiAdapter adapter = adapter(model, List.of(), name -> true, null, compaction, memory);

        AgentResponse first = adapter.execute(new AgentCommand("Frage eins", "ctx-1"), SYSTEM_PROMPT, 5);
        assertThat(first.usage()).isEqualTo(new TokenUsage(9000, 50));

        AgentResponse second = adapter.execute(new AgentCommand("Frage zwei", "ctx-1"), SYSTEM_PROMPT, 5);

        // Der zweite Turn komprimiert allein wegen der gemessenen 9000 Prompt-Tokens.
        assertThat(ScriptedChatModel.texts(model.prompt(1)).get(0)).isEqualTo("Fasse kurz zusammen.");
        assertThat(ScriptedChatModel.texts(model.prompt(2)))
                .contains("[Zusammenfassung früherer Konversation]\nZusammenfassung der alten Runde.");
        assertThat(second.content()).isEqualTo("Antwort zwei");
        assertThat(second.usage().promptTokens()).isEqualTo(250);
    }

    // --- Spawn-Tiefe -----------------------------------------------------------------

    @Test
    void spawnAgentRunsSubAgentWithOwnPromptAndReturnsItsAnswer() {
        ScriptedChatModel model = ScriptedChatModel.of(
                ScriptedChatModel.toolCall("spawn_agent", "{\"prompt\":\"Teilaufgabe\"}"),
                ScriptedChatModel.answer("Sub-Antwort"),
                ScriptedChatModel.answer("Haupt-Antwort: Sub-Antwort"));

        AtomicReference<AiProviderPort> self = new AtomicReference<>();
        SpawnAgentTool spawnTool = new SpawnAgentTool(
                (command, systemPrompt, maxIterations) -> self.get().execute(command, systemPrompt, maxIterations), 1);
        OllamaAiAdapter adapter = adapter(model, List.of(spawnTool));
        self.set(adapter);

        AgentResponse response = adapter.execute(new AgentCommand("Delegiere", null), SYSTEM_PROMPT, 5);

        assertThat(response.content()).isEqualTo("Haupt-Antwort: Sub-Antwort");
        assertThat(response.iterations()).isEqualTo(2);
        assertThat(response.toolInvocations()).singleElement()
                .extracting(invocation -> unquote(invocation.result())).isEqualTo("Sub-Antwort");
        assertThat(model.callCount()).isEqualTo(3);
        // Der Sub-Agent bekommt einen eigenen System-Prompt, nicht den des Haupt-Agenten.
        assertThat(ScriptedChatModel.texts(model.prompt(1)).get(0)).contains("Du bist ein Sub-Agent");
    }

    @Test
    void spawnDepthLimitStopsRecursionAtConfiguredDepth() {
        ScriptedChatModel model = ScriptedChatModel.of(
                ScriptedChatModel.toolCall("spawn_agent", "{\"prompt\":\"Teilaufgabe\"}"),
                ScriptedChatModel.toolCall("spawn_agent", "{\"prompt\":\"Noch tiefer\"}"),
                ScriptedChatModel.answer("Haupt-Antwort nach Tiefenlimit"));

        AtomicReference<AiProviderPort> self = new AtomicReference<>();
        SpawnAgentTool spawnTool = new SpawnAgentTool(
                (command, systemPrompt, maxIterations) -> self.get().execute(command, systemPrompt, maxIterations), 1);
        OllamaAiAdapter adapter = adapter(model, List.of(spawnTool));
        self.set(adapter);

        AgentResponse response = adapter.execute(new AgentCommand("Delegiere rekursiv", null), SYSTEM_PROMPT, 5);

        // Kein dritter Agent: das Skript hätte sonst keine Antwort mehr und der Lauf bräche ab.
        assertThat(model.callCount()).isEqualTo(3);
        long subAgentRuns = model.prompts().stream()
                .map(ScriptedChatModel::texts)
                .map(texts -> texts.get(0))
                .filter(text -> text.contains("Du bist ein Sub-Agent"))
                .count();
        assertThat(subAgentRuns).isEqualTo(1);

        // Der Sub-Agent scheitert an der Tiefenbegrenzung und meldet den Fehler zurück.
        assertThat(response.content()).isEqualTo("Haupt-Antwort nach Tiefenlimit");
        assertThat(unquote(response.toolInvocations().get(0).result())).contains("Fehler beim Sub-Agenten");
    }

    // --- Hilfen ----------------------------------------------------------------------

    private static OllamaAiAdapter adapter(ScriptedChatModel model, List<AgentTool> tools) {
        return adapter(model, tools, name -> true, null, null, newMemory());
    }

    private static OllamaAiAdapter adapter(ScriptedChatModel model, List<AgentTool> tools, ToolPolicy policy) {
        return adapter(model, tools, policy, null, null, newMemory());
    }

    private static OllamaAiAdapter adapter(ScriptedChatModel model, List<AgentTool> tools, ToolPolicy policy,
                                           HookCallback hooks, CompactionService compaction, ChatMemory memory) {
        return new OllamaAiAdapter(model, TOOL_CALLING_MANAGER, tools,
                provider(null), memory, policy,
                provider(hooks), provider(compaction), provider(null), provider(null));
    }

    private static ChatMemory newMemory() {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(50)
                .build();
    }

    /** Tool-Ergebnisse eines aufgezeichneten Prompts ({@code ToolResponseMessage}, nicht {@code getText()}). */
    private static List<String> toolResults(Prompt prompt) {
        return prompt.getInstructions().stream()
                .filter(ToolResponseMessage.class::isInstance)
                .map(ToolResponseMessage.class::cast)
                .flatMap(message -> message.getResponses().stream())
                .map(ToolResponseMessage.ToolResponse::responseData)
                .map(AgentEvalScenariosTest::unquote)
                .toList();
    }

    /** Der Aufrufmanager serialisiert Text-Ergebnisse als JSON-String (mit Anführungszeichen). */
    private static String unquote(String toolResult) {
        if (toolResult != null && toolResult.length() >= 2
                && toolResult.startsWith("\"") && toolResult.endsWith("\"")) {
            return toolResult.substring(1, toolResult.length() - 1);
        }
        return toolResult;
    }

    private static List<String> offeredToolNames(Prompt prompt) {
        ToolCallingChatOptions options = (ToolCallingChatOptions) prompt.getOptions();
        return options.getToolCallbacks().stream()
                .map(callback -> callback.getToolDefinition().name())
                .toList();
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    /** Nur zur Dokumentation der DI-Abhängigkeit, die im Eval-Lauf nicht gebraucht wird. */
    @SuppressWarnings("unused")
    private static ObjectProvider<McpToolRegistry> noMcp() {
        return provider(null);
    }
}
