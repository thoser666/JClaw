package biz.brumm.eval;

import biz.brumm.config.CompactionProperties;
import biz.brumm.config.ToolPolicyProperties;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.model.HookContext;
import biz.brumm.domain.model.HookResult;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.HookCallback;
import biz.brumm.domain.port.out.ToolPolicy;
import biz.brumm.infrastructure.adapter.out.ai.DefaultToolPolicy;
import biz.brumm.infrastructure.adapter.out.ai.tool.DateTimeTool;
import biz.brumm.infrastructure.adapter.out.ai.tool.SpawnAgentTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.UserMessage;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Eval-Suite für den Agenten-Kern. Jedes Szenario läuft gegen beide Provider — Ollama
 * (skriptbares {@code ChatModel}) und OpenAI-kompatibel (skriptbarer HTTP-Endpunkt) —, damit
 * Unterschiede zwischen den Adaptern auffallen. Ein Skript, ein Testkörper, zwei Adapter.
 * <p>
 * Zwei Szenarien laufen nur gegen Ollama, weil der OpenAI-Adapter die Eigenschaft nicht hat:
 * Tool-Hooks werden dort nicht ausgewertet, und ein überschrittenes Iterationslimit endet dort
 * ohne Ausnahme.
 */
class AgentEvalScenariosTest {

    static Stream<EvalRunner.Provider> providers() {
        return Stream.of(EvalRunner.Provider.OLLAMA, EvalRunner.Provider.OPENAI);
    }

    // --- Tool-Loop -------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void toolLoopSendsToolResultBackToModelUntilFinalAnswer(EvalRunner.Provider provider) {
        EvalProbeTool probe = new EvalProbeTool();
        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.toolCall(EvalProbeTool.NAME, "{\"value\":\"eins\"}"),
                EvalStep.toolCall("getCurrentDateTime", "{}"),
                EvalStep.answer("Fertig nach zwei Werkzeugen.")),
                List.of(probe, new DateTimeTool()))) {

            AgentResponse response = runner.run("Prüfe zwei Werkzeuge", null, 5);

            assertThat(response.content()).isEqualTo("Fertig nach zwei Werkzeugen.");
            assertThat(response.iterations()).isEqualTo(3);
            assertThat(response.toolInvocations()).hasSize(2);
            assertThat(response.toolInvocations().get(0).name()).isEqualTo(EvalProbeTool.NAME);
            assertThat(EvalRunner.unquote(response.toolInvocations().get(0).result())).isEqualTo("probe:eins");
            assertThat(response.toolInvocations().get(1).name()).isEqualTo("getCurrentDateTime");
            assertThat(EvalRunner.unquote(response.toolInvocations().get(1).result()))
                    .matches("\\d{4}-\\d{2}-\\d{2}T.*");
            assertThat(probe.calls()).isEqualTo(1);
            assertThat(probe.inputs()).containsExactly("eins");

            // Das Modell bekommt die echten Tool-Ergebnisse zurück, in Aufruf-Reihenfolge.
            assertThat(runner.modelCalls()).isEqualTo(3);
            assertThat(runner.toolResults(1)).containsExactly("probe:eins");
            assertThat(runner.toolResults(2)).hasSize(2);
            assertThat(runner.toolResults(2).get(0)).isEqualTo("probe:eins");
            assertThat(runner.toolResults(2).get(1)).matches("\\d{4}-\\d{2}-\\d{2}T.*");
        }
    }

    // --- Tool-Policy -----------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void policyDeniedToolIsNotOfferedToTheModel(EvalRunner.Provider provider) {
        try (EvalRunner runner = runner(provider,
                List.of(EvalStep.answer("ok")),
                List.of(new EvalProbeTool(), new DateTimeTool()),
                allowProbeOnly())) {

            runner.run("Nur Probe erlaubt", null, 5);

            assertThat(runner.offeredTools(0)).containsExactly(EvalProbeTool.NAME);
        }
    }

    /**
     * Verlangt das Modell ein gesperrtes Werkzeug, wird der Aufruf abgewiesen: es bekommt eine
     * Fehlermeldung als Tool-Ergebnis und beendet den Lauf mit einer normalen Antwort.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void policyDeniedToolCallReturnsToolErrorAndRunEndsCleanly(EvalRunner.Provider provider) {
        EvalProbeTool probe = new EvalProbeTool();
        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.toolCall("getCurrentDateTime", "{}"),
                EvalStep.answer("Ich kann die Uhrzeit nicht abrufen.")),
                List.of(probe, new DateTimeTool()),
                allowProbeOnly())) {

            AgentResponse response = runner.run("Wie spät?", null, 5);

            assertThat(response.content()).isEqualTo("Ich kann die Uhrzeit nicht abrufen.");
            assertThat(response.iterations()).isEqualTo(2);
            assertThat(response.toolInvocations()).hasSize(1);
            String result = EvalRunner.unquote(response.toolInvocations().get(0).result());
            assertThat(result).contains("getCurrentDateTime");
            assertThat(result).doesNotMatch("\\d{4}-\\d{2}-\\d{2}T.*");
            assertThat(probe.calls()).isZero();

            assertThat(runner.modelCalls()).isEqualTo(2);
            assertThat(runner.toolResults(1)).hasSize(1);
            assertThat(runner.toolResults(1).get(0)).contains("getCurrentDateTime");
        }
    }

    /**
     * Mischfall: erlaubtes und gesperrtes Werkzeug in einer Antwort. Das erlaubte läuft, das
     * gesperrte bekommt eine Fehlermeldung — beide Ergebnisse stehen in Aufruf-Reihenfolge.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void mixedToolBatchExecutesAllowedToolAndReportsDeniedOne(EvalRunner.Provider provider) {
        EvalProbeTool probe = new EvalProbeTool();
        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.toolCalls(
                        EvalStep.call(EvalProbeTool.NAME, "{\"value\":\"eins\"}"),
                        EvalStep.call("getCurrentDateTime", "{}")),
                EvalStep.answer("Teilweise erledigt.")),
                List.of(probe, new DateTimeTool()),
                allowProbeOnly())) {

            AgentResponse response = runner.run("Beides bitte", null, 5);

            assertThat(response.content()).isEqualTo("Teilweise erledigt.");
            assertThat(response.iterations()).isEqualTo(2);
            assertThat(probe.calls()).isEqualTo(1);
            assertThat(response.toolInvocations()).hasSize(2);
            assertThat(EvalRunner.unquote(response.toolInvocations().get(0).result())).isEqualTo("probe:eins");
            assertThat(EvalRunner.unquote(response.toolInvocations().get(1).result()))
                    .contains("getCurrentDateTime")
                    .doesNotMatch("\\d{4}-\\d{2}-\\d{2}T.*");

            assertThat(runner.toolResults(1)).hasSize(2);
            assertThat(runner.toolResults(1).get(0)).isEqualTo("probe:eins");
            assertThat(runner.toolResults(1).get(1)).contains("getCurrentDateTime");
        }
    }

    // --- Compaction ------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void compactionSummarisesHistoryBeforeTheModelSeesIt(EvalRunner.Provider provider) {
        CompactionProperties properties = new CompactionProperties(true, 2, 1, "Fasse kurz zusammen.", 0);
        ChatMemory memory = newMemory();
        memory.add("ctx-1", List.of(
                new UserMessage("a"), new UserMessage("b"),
                new UserMessage("c"), new UserMessage("d")));

        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.answer("Kurzfassung: a, b und c besprochen."),
                EvalStep.answer("Antwort nach Compaction.")),
                List.of(), name -> true, null, properties, memory)) {

            AgentResponse response = runner.run("neue Frage", "ctx-1", 5);

            // 1. Aufruf: Zusammenfassung der alten Nachrichten.
            assertThat(runner.messageTexts(0).get(0)).isEqualTo("Fasse kurz zusammen.");
            assertThat(runner.messageTexts(0).get(1))
                    .contains("a").contains("b").contains("c").doesNotContain("d");

            // 2. Aufruf: System-Prompt, Zusammenfassung, letzte Nachricht, neue Frage.
            assertThat(runner.messageTexts(1)).containsExactly(
                    EvalRunner.SYSTEM_PROMPT,
                    "[Zusammenfassung früherer Konversation]\nKurzfassung: a, b und c besprochen.",
                    "d",
                    "neue Frage");

            assertThat(response.content()).isEqualTo("Antwort nach Compaction.");
            assertThat(runner.modelCalls()).isEqualTo(2);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void compactionUsesMeasuredTokensInsteadOfMessageCount(EvalRunner.Provider provider) {
        // Nachrichten-Schwelle 20 ist weit weg, Token-Schwelle 8000 wird in Turn 1 gemessen.
        CompactionProperties properties = new CompactionProperties(true, 20, 1, "Fasse kurz zusammen.", 8000);
        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.answer("Antwort eins", 9000, 50),
                EvalStep.answer("Zusammenfassung der alten Runde."),
                EvalStep.answer("Antwort zwei", 250, 20)),
                List.of(), name -> true, null, properties, newMemory())) {

            AgentResponse first = runner.run("Frage eins", "ctx-1", 5);
            assertThat(first.usage()).isEqualTo(new TokenUsage(9000, 50));

            AgentResponse second = runner.run("Frage zwei", "ctx-1", 5);

            // Der zweite Turn komprimiert allein wegen der gemessenen 9000 Prompt-Tokens.
            assertThat(runner.messageTexts(1).get(0)).isEqualTo("Fasse kurz zusammen.");
            assertThat(runner.messageTexts(2))
                    .contains("[Zusammenfassung früherer Konversation]\nZusammenfassung der alten Runde.");
            assertThat(second.content()).isEqualTo("Antwort zwei");
            assertThat(second.usage().promptTokens()).isEqualTo(250);
        }
    }

    // --- Spawn-Tiefe -----------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void spawnAgentRunsSubAgentWithOwnPromptAndReturnsItsAnswer(EvalRunner.Provider provider) {
        AtomicReference<AiProviderPort> self = new AtomicReference<>();
        SpawnAgentTool spawnTool = new SpawnAgentTool(
                (command, systemPrompt, maxIterations) -> self.get().execute(command, systemPrompt, maxIterations), 1);
        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.toolCall("spawn_agent", "{\"prompt\":\"Teilaufgabe\"}"),
                EvalStep.answer("Sub-Antwort"),
                EvalStep.answer("Haupt-Antwort: Sub-Antwort")),
                List.of(spawnTool))) {
            self.set(runner.provider());

            AgentResponse response = runner.run("Delegiere", null, 5);

            assertThat(response.content()).isEqualTo("Haupt-Antwort: Sub-Antwort");
            assertThat(response.iterations()).isEqualTo(2);
            assertThat(response.toolInvocations()).hasSize(1);
            assertThat(EvalRunner.unquote(response.toolInvocations().get(0).result())).isEqualTo("Sub-Antwort");
            assertThat(runner.modelCalls()).isEqualTo(3);
            // Der Sub-Agent bekommt einen eigenen System-Prompt, nicht den des Haupt-Agenten.
            assertThat(runner.messageTexts(1).get(0)).contains("Du bist ein Sub-Agent");
        }
    }

    // --- Tool-Hooks ---------------------------------------------------------------

    /**
     * Blockiert {@code before_tool_call} das Werkzeug, laeuft es nicht: kein Zugriff auf das
     * Werkzeug, keine Tool-Invocation, und der Lauf endet mit einer normalen Antwort.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void hookBlockStopsToolExecutionBeforeTheToolRuns(EvalRunner.Provider provider) {
        EvalProbeTool probe = new EvalProbeTool();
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

        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.toolCall(EvalProbeTool.NAME, "{\"value\":\"gesperrt\"}")),
                List.of(probe), name -> true, blockingHook, null, newMemory())) {

            AgentResponse response = runner.run("Probe bitte", null, 5);

            assertThat(response.content()).isEqualTo("Tool-Aufruf blockiert durch Hook.");
            assertThat(response.iterations()).isEqualTo(1);
            assertThat(response.toolInvocations()).isEmpty();
            assertThat(probe.calls()).isZero();
            assertThat(runner.modelCalls()).isEqualTo(1);
        }
    }

    /**
     * {@code after_tool_call} bekommt Name und Ergebnis des ausgefuehrten Werkzeugs — in beiden
     * Adaptern. Das genaue Ergebnisformat ist Provider-Sache, deshalb prueft der Test nur Name
     * und Anzahl.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void afterToolCallHookSeesTheToolResult(EvalRunner.Provider provider) {
        EvalProbeTool probe = new EvalProbeTool();
        List<String> afterHookCalls = new java.util.concurrent.CopyOnWriteArrayList<>();
        HookCallback recordingHook = new HookCallback() {
            @Override
            public List<HookResult> executeStage(String stage, HookContext context) {
                return List.of();
            }

            @Override
            public HookResult beforeToolCall(String toolName, String toolArgs) {
                return HookResult.proceed("eval-recorder");
            }

            @Override
            public void afterToolCall(String toolName, String result) {
                afterHookCalls.add(toolName + "|" + result);
            }
        };

        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.toolCall(EvalProbeTool.NAME, "{\"value\":\"beobachtet\"}"),
                EvalStep.answer("Fertig")),
                List.of(probe), name -> true, recordingHook, null, newMemory())) {

            AgentResponse response = runner.run("Probe bitte", null, 5);

            assertThat(response.content()).isEqualTo("Fertig");
            assertThat(probe.calls()).isEqualTo(1);
            assertThat(afterHookCalls).hasSize(1);
            assertThat(afterHookCalls.get(0)).startsWith(EvalProbeTool.NAME + "|");
        }
    }

    // --- Nur Ollama: Eigenschaften, die der OpenAI-Adapter nicht hat -----------------

    /**
     * Spawn-Tiefe: Der OpenAI-Adapter wirft bei erschöpftem Iterationslimit keine Ausnahme,
     * deshalb prüft dieses Szenario die Begrenzung nur gegen Ollama.
     */
    @Test
    void spawnDepthLimitStopsRecursionAtConfiguredDepth() {
        AtomicReference<AiProviderPort> self = new AtomicReference<>();
        SpawnAgentTool spawnTool = new SpawnAgentTool(
                (command, systemPrompt, maxIterations) -> self.get().execute(command, systemPrompt, maxIterations), 1);
        try (EvalRunner runner = runner(EvalRunner.Provider.OLLAMA, List.of(
                EvalStep.toolCall("spawn_agent", "{\"prompt\":\"Teilaufgabe\"}"),
                EvalStep.toolCall("spawn_agent", "{\"prompt\":\"Noch tiefer\"}"),
                EvalStep.answer("Haupt-Antwort nach Tiefenlimit")),
                List.of(spawnTool))) {
            self.set(runner.provider());

            AgentResponse response = runner.run("Delegiere rekursiv", null, 5);

            // Kein dritter Agent: das Skript hätte sonst keine Antwort mehr.
            assertThat(runner.modelCalls()).isEqualTo(3);
            long subAgentRuns = java.util.stream.IntStream.range(0, runner.modelCalls())
                    .mapToObj(runner::messageTexts)
                    .filter(texts -> !texts.isEmpty() && texts.get(0).contains("Du bist ein Sub-Agent"))
                    .count();
            assertThat(subAgentRuns).isEqualTo(1);

            assertThat(response.content()).isEqualTo("Haupt-Antwort nach Tiefenlimit");
            assertThat(EvalRunner.unquote(response.toolInvocations().get(0).result()))
                    .contains("Fehler beim Sub-Agenten");
        }
    }

    // --- Hilfen ----------------------------------------------------------------------

    private static EvalRunner runner(EvalRunner.Provider provider, List<EvalStep> steps, List<AgentTool> tools) {
        return runner(provider, steps, tools, name -> true);
    }

    private static EvalRunner runner(EvalRunner.Provider provider, List<EvalStep> steps, List<AgentTool> tools,
                                     ToolPolicy policy) {
        return EvalRunner.create(provider, steps, tools, policy, null, null, newMemory());
    }

    private static EvalRunner runner(EvalRunner.Provider provider, List<EvalStep> steps, List<AgentTool> tools,
                                     ToolPolicy policy, HookCallback hooks, CompactionProperties compaction,
                                     ChatMemory memory) {
        return EvalRunner.create(provider, steps, tools, policy, hooks, compaction, memory);
    }

    private static ToolPolicy allowProbeOnly() {
        return new DefaultToolPolicy(new ToolPolicyProperties(List.of(EvalProbeTool.NAME), List.of()));
    }

    private static ChatMemory newMemory() {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(50)
                .build();
    }
}
