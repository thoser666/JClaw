package biz.brumm.eval;

import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.RunBudget;
import biz.brumm.domain.model.RunBudgetKind;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.service.AgentLoopLimitExceededException;
import biz.brumm.domain.service.RunBudgetExceededException;
import biz.brumm.infrastructure.adapter.out.ai.tool.SpawnAgentTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Issue #50: Laufzeit-Budgets gegen beide Agent-Adapter. */
class RunBudgetEvalScenariosTest {

    static Stream<EvalRunner.Provider> providers() {
        return Stream.of(EvalRunner.Provider.OLLAMA, EvalRunner.Provider.OPENAI);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void toolLimitExecutesExactlyTheAllowedToolCalls(EvalRunner.Provider provider) {
        EvalProbeTool probe = new EvalProbeTool();
        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.toolCall(EvalProbeTool.NAME, "{\"value\":\"eins\"}"),
                EvalStep.toolCall(EvalProbeTool.NAME, "{\"value\":\"zwei\"}"),
                EvalStep.answer("nie erreicht")), List.of(probe))) {
            RunBudget budget = new RunBudget(Duration.ZERO, 1, 0);

            assertThatThrownBy(() -> run(runner, "Budget-Tools", budget))
                    .isInstanceOfSatisfying(RunBudgetExceededException.class, ex -> {
                        assertThat(ex.kind()).isEqualTo(RunBudgetKind.TOOL_CALLS);
                        assertThat(ex.limit()).isEqualTo(1);
                        assertThat(ex.used()).isEqualTo(1);
                        assertThat(ex.getMessage()).contains("Lauf-Budget", "Tool-Limit", "1");
                    })
                    .isNotInstanceOf(AgentLoopLimitExceededException.class);
            assertThat(probe.calls()).isEqualTo(1);
            assertThat(runner.modelCalls()).isEqualTo(2);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void tokenLimitStopsBeforeTheNextModelCallAndNamesLimitAndUsage(EvalRunner.Provider provider) {
        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.answer("zu viele Tokens", 60, 50),
                EvalStep.answer("nie erreicht")), List.of())) {
            RunBudget budget = new RunBudget(Duration.ZERO, 0, 100);

            assertThatThrownBy(() -> run(runner, "Budget-Tokens", budget))
                    .isInstanceOfSatisfying(RunBudgetExceededException.class, ex -> {
                        assertThat(ex.kind()).isEqualTo(RunBudgetKind.TOKENS);
                        assertThat(ex.limit()).isEqualTo(100);
                        assertThat(ex.used()).isEqualTo(110);
                        assertThat(ex.getMessage()).contains("Lauf-Budget", "Token-Limit", "110", "100");
                    });
            assertThat(runner.modelCalls()).isEqualTo(1);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void durationLimitStopsAfterToolAndStartsNoFurtherToolOrModelCall(EvalRunner.Provider provider) {
        AtomicLong clock = new AtomicLong();
        AdvancingTool tool = new AdvancingTool(clock);
        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.toolCalls(
                        EvalStep.call(AdvancingTool.NAME, "{\"value\":\"eins\"}"),
                        EvalStep.call(AdvancingTool.NAME, "{\"value\":\"zwei\"}")),
                EvalStep.answer("nie erreicht")), List.of(tool))) {
            RunBudget budget = new RunBudget(Duration.ofSeconds(1), 0, 0, clock::get);

            assertThatThrownBy(() -> run(runner, "Budget-Zeit", budget))
                    .isInstanceOfSatisfying(RunBudgetExceededException.class, ex -> {
                        assertThat(ex.kind()).isEqualTo(RunBudgetKind.DURATION);
                        assertThat(ex.limit()).isEqualTo(1000);
                        assertThat(ex.used()).isEqualTo(2000);
                        assertThat(ex.getMessage()).contains("Lauf-Budget", "Zeitlimit", "2000", "1000");
                    });
            assertThat(tool.calls()).isEqualTo(1);
            assertThat(runner.modelCalls()).isEqualTo(1);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void zeroLimitsDisableTheRunBudget(EvalRunner.Provider provider) {
        EvalProbeTool probe = new EvalProbeTool();
        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.toolCall(EvalProbeTool.NAME, "{\"value\":\"eins\"}"),
                EvalStep.answer("Fertig", 5000, 5000)), List.of(probe))) {
            RunBudget budget = new RunBudget(Duration.ZERO, 0, 0);

            var response = run(runner, "Budget-aus", budget);

            assertThat(response.content()).isEqualTo("Fertig");
            assertThat(probe.calls()).isEqualTo(1);
            assertThat(runner.modelCalls()).isEqualTo(2);
            assertThat(budget.tokensUsed()).isEqualTo(10_000);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("providers")
    void subAgentSharesTheParentBudgetAndCannotExceedIt(EvalRunner.Provider provider) {
        AtomicReference<AiProviderPort> self = new AtomicReference<>();
        SpawnAgentTool spawnTool = new SpawnAgentTool(
                (command, systemPrompt, maxIterations) ->
                        self.get().execute(command, systemPrompt, maxIterations), 2);
        EvalProbeTool probe = new EvalProbeTool();
        try (EvalRunner runner = runner(provider, List.of(
                EvalStep.toolCall("spawn_agent", "{\"prompt\":\"Teilaufgabe\"}"),
                EvalStep.toolCalls(
                        EvalStep.call(EvalProbeTool.NAME, "{\"value\":\"erlaubt\"}"),
                        EvalStep.call(EvalProbeTool.NAME, "{\"value\":\"verboten\"}")),
                EvalStep.answer("nie erreicht")), List.of(spawnTool, probe))) {
            self.set(runner.provider());
            RunBudget budget = new RunBudget(Duration.ZERO, 2, 0);

            assertThatThrownBy(() -> run(runner, "Delegiere", budget))
                    .isInstanceOfSatisfying(RunBudgetExceededException.class, ex -> {
                        assertThat(ex.kind()).isEqualTo(RunBudgetKind.TOOL_CALLS);
                        assertThat(ex.limit()).isEqualTo(2);
                        assertThat(ex.used()).isEqualTo(2);
                    });
            assertThat(probe.calls()).isEqualTo(1);
            assertThat(budget.toolCallsUsed()).isEqualTo(2);
            assertThat(runner.modelCalls()).isEqualTo(2);
        }
    }

    @Test
    void hookBlockRemainsDistinguishableFromBudgetAbort() {
        EvalProbeTool probe = new EvalProbeTool();
        biz.brumm.domain.port.out.HookCallback blockingHook = new biz.brumm.domain.port.out.HookCallback() {
            @Override
            public List<biz.brumm.domain.model.HookResult> executeStage(String stage,
                                                                        biz.brumm.domain.model.HookContext context) {
                return List.of();
            }

            @Override
            public biz.brumm.domain.model.HookResult beforeToolCall(String toolName, String toolArgs) {
                return biz.brumm.domain.model.HookResult.block("guard", "gesperrt");
            }

            @Override
            public void afterToolCall(String toolName, String result) {
                // nichts zu tun
            }
        };
        try (EvalRunner runner = EvalRunner.create(EvalRunner.Provider.OLLAMA,
                List.of(EvalStep.toolCall(EvalProbeTool.NAME, "{\"value\":\"x\"}")),
                List.of(probe), name -> true, blockingHook, null, newMemory())) {
            RunBudget budget = new RunBudget(Duration.ZERO, 1, 0);

            var response = run(runner, "Hook blockt", budget);

            assertThat(response.content()).isEqualTo("Tool-Aufruf blockiert durch Hook.");
            assertThat(budget.toolCallsUsed()).isZero();
            assertThat(probe.calls()).isZero();
        }
    }

    private static biz.brumm.domain.model.AgentResponse run(EvalRunner runner, String prompt, RunBudget budget) {
        return runner.provider().execute(new AgentCommand(prompt, null, budget),
                EvalRunner.SYSTEM_PROMPT, 5);
    }

    private static EvalRunner runner(EvalRunner.Provider provider, List<EvalStep> steps, List<AgentTool> tools) {
        return EvalRunner.create(provider, steps, tools, name -> true, null, null, newMemory());
    }

    @SuppressWarnings({"deprecation", "java:S1874"})
    private static ChatMemory newMemory() {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(50)
                .build();
    }

    static final class AdvancingTool implements AgentTool {

        static final String NAME = "advancing_probe";

        private final AtomicLong clock;
        private final AtomicInteger calls = new AtomicInteger();

        AdvancingTool(AtomicLong clock) {
            this.clock = clock;
        }

        @Tool(name = NAME, description = "Zaehlt Aufrufe und stellt die Uhr weiter.")
        public String probe(@ToolParam(description = "Wert") String value) {
            calls.incrementAndGet();
            clock.addAndGet(Duration.ofSeconds(2).toNanos());
            return "probe:" + value;
        }

        int calls() {
            return calls.get();
        }
    }
}
