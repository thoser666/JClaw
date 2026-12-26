package biz.brumm.domain.service;

import biz.brumm.config.ClawAgentProperties;
import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.RunBudgetProperties;
import biz.brumm.config.SessionProperties;
import biz.brumm.config.SkillProperties;
import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.GoalStatus;
import biz.brumm.domain.model.RunBudgetKind;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.model.RunTrajectory;
import biz.brumm.domain.model.Session;
import biz.brumm.domain.model.ToolInvocation;
import biz.brumm.domain.model.SessionGoal;
import biz.brumm.domain.model.Skill;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.ConversationStore;
import biz.brumm.domain.port.out.PluginHookDispatcher;
import biz.brumm.domain.port.out.SessionStore;
import biz.brumm.domain.port.out.SkillProvider;
import biz.brumm.domain.port.out.TelemetryPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClawAgentServiceTest {

    @Mock
    private AiProviderPort aiProviderPort;

    @Mock
    private SkillProvider skillProvider;

    @Mock
    private SessionStore sessionStore;

    @Mock
    private ConversationStore conversationStore;

    @Mock
    private GoalService goalService;

    @Mock
    private AuditService auditService;

    @Mock
    private RunHistoryService runHistoryService;

    private final PluginHookDispatcher pluginHooks = PluginHookDispatcher.noop();

    private SessionService sessionService() {
        return new SessionService(sessionStore, conversationStore,
                new SessionProperties("none", 4, 60),
                new CredentialLeakGuard(new GuardrailProperties(false, List.of(), List.of()), null),
                pluginHooks, goalService);
    }

    @Test
    void handlePassesSystemPromptAndMaxIterationsToProvider() {
        ClawAgentProperties properties = new ClawAgentProperties(8, 10);
        ClawAgentService service = new ClawAgentService(aiProviderPort, properties,
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks, goalService);
        AgentResponse expected = AgentResponse.of("Antwort");
        when(skillProvider.findAll()).thenReturn(List.of());
        when(sessionStore.findById("ctx-1")).thenReturn(Optional.empty());
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(aiProviderPort.execute(any(AgentCommand.class), contains("JClaw"), eq(8))).thenReturn(expected);

        AgentResponse result = service.handle(new AgentCommand("Aufgabe", "ctx-1"));

        assertThat(result.content()).isEqualTo("Antwort");
        assertThat(result.sessionId()).isEqualTo("ctx-1");
        ArgumentCaptor<AgentCommand> captor = ArgumentCaptor.forClass(AgentCommand.class);
        verify(aiProviderPort).execute(captor.capture(), contains("JClaw"), eq(8));
        assertThat(captor.getValue().budget()).isNotNull();
    }

    @Test
    void handlePassesActiveCallerContextToProviderAndRestoresIt() {
        ClawAgentService service = new ClawAgentService(aiProviderPort, new ClawAgentProperties(8, 10),
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks, goalService);
        CallerContext restricted = new CallerContext("token:k1", Set.of("readFile"), false, false, Set.of("ch-1"));
        when(skillProvider.findAll()).thenReturn(List.of());
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), anyInt()))
                .thenReturn(AgentResponse.of("ok"));

        try (var _ = CallerContextHolder.activate(restricted)) {
            service.handle(new AgentCommand("Aufgabe", null));
        }

        ArgumentCaptor<AgentCommand> captor = ArgumentCaptor.forClass(AgentCommand.class);
        verify(aiProviderPort).execute(captor.capture(), any(String.class), anyInt());
        assertThat(captor.getValue().caller()).isEqualTo(restricted);
        assertThat(CallerContextHolder.current()).isNull();
    }

    @Test
    void handlePropagatesRunBudgetAbortAndAuditsIt() {
        ClawAgentService service = new ClawAgentService(aiProviderPort, new ClawAgentProperties(8, 10),
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks,
                goalService, auditService, RunBudgetProperties.defaults());
        when(skillProvider.findAll()).thenReturn(List.of());
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), anyInt()))
                .thenThrow(new RunBudgetExceededException(RunBudgetKind.TOKENS, 100, 120));

        assertThatThrownBy(() -> service.handle(new AgentCommand("Aufgabe", null)))
                .isInstanceOfSatisfying(RunBudgetExceededException.class, ex -> {
                    assertThat(ex.kind()).isEqualTo(RunBudgetKind.TOKENS);
                    assertThat(ex.limit()).isEqualTo(100);
                    assertThat(ex.used()).isEqualTo(120);
                });
        verify(auditService).recordBestEffort(AuditEventTypes.AGENT_BUDGET_EXCEEDED, AuditOutcome.BLOCKED,
                AuditService.SYSTEM_ACTOR, null, "run",
                Map.of("budgetType", "TOKENS", "limit", "100", "used", "120"));
    }

    @Test
    void handleAddsTokenUsageToTheSessionAndReturnsIt() {
        ClawAgentProperties properties = new ClawAgentProperties(8, 10);
        ClawAgentService service = new ClawAgentService(aiProviderPort, properties,
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks, goalService);
        Instant now = Instant.parse("2026-12-13T10:00:00Z");
        when(skillProvider.findAll()).thenReturn(List.of());
        when(sessionStore.findById("ctx-1"))
                .thenReturn(Optional.of(new Session("ctx-1", "Test", null, now, now, now, 100, 50)));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), eq(8)))
                .thenReturn(new AgentResponse("Antwort", now, List.of(), 2, null, new TokenUsage(30, 12)));

        AgentResponse result = service.handle(new AgentCommand("Aufgabe", "ctx-1"));

        assertThat(result.usage()).isEqualTo(new TokenUsage(30, 12));
        ArgumentCaptor<Session> saved = ArgumentCaptor.forClass(Session.class);
        verify(sessionStore, atLeastOnce()).save(saved.capture());
        Session last = saved.getAllValues().getLast();
        assertThat(last.promptTokens()).isEqualTo(130);
        assertThat(last.completionTokens()).isEqualTo(62);
    }

    @Test
    void handleBlocksTheRunWhenTheGoalTokenBudgetIsExhausted() {
        ClawAgentService service = new ClawAgentService(aiProviderPort, new ClawAgentProperties(8, 10),
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks, goalService);
        Instant now = Instant.parse("2026-12-13T10:00:00Z");
        when(sessionStore.findById("ctx-1"))
                .thenReturn(Optional.of(new Session("ctx-1", "Test", null, now, now, now, 600, 450)));
        when(goalService.enforceTokenBudget("ctx-1", 1050L)).thenReturn(Optional.of(
                new SessionGoal("ctx-1", "Ziel", GoalStatus.BUDGET_LIMITED, null, 1000L, now, null)));

        AgentResponse result = service.handle(new AgentCommand("Aufgabe", "ctx-1"));

        assertThat(result.content()).contains("Token-Budget des Ziels erreicht", "1050", "1000");
        assertThat(result.iterations()).isZero();
        assertThat(result.sessionId()).isEqualTo("ctx-1");
        verify(aiProviderPort, never()).execute(any(AgentCommand.class), any(String.class), anyInt());
    }

    @Test
    void handleEnforcesTheGoalBudgetWhenTheTurnExceedsIt() {
        ClawAgentService service = new ClawAgentService(aiProviderPort, new ClawAgentProperties(8, 10),
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks, goalService);
        Instant now = Instant.parse("2026-12-13T10:00:00Z");
        when(skillProvider.findAll()).thenReturn(List.of());
        when(sessionStore.findById("ctx-1"))
                .thenReturn(Optional.of(new Session("ctx-1", "Test", null, now, now, now, 400, 300)));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), eq(8)))
                .thenReturn(new AgentResponse("Antwort", now, List.of(), 1, null, new TokenUsage(200, 150)));
        when(goalService.enforceTokenBudget("ctx-1", 700L)).thenReturn(Optional.empty());
        when(goalService.enforceTokenBudget("ctx-1", 1050L)).thenReturn(Optional.of(
                new SessionGoal("ctx-1", "Ziel", GoalStatus.BUDGET_LIMITED, "Notiz", 900L, now, null)));

        AgentResponse result = service.handle(new AgentCommand("Aufgabe", "ctx-1"));

        assertThat(result.content()).isEqualTo("Antwort");
        assertThat(result.usage()).isEqualTo(new TokenUsage(200, 150));
    }

    @Test
    void handleUsesConfiguredMaxIterations() {
        ClawAgentProperties properties = new ClawAgentProperties(3, 10);
        ClawAgentService service = new ClawAgentService(aiProviderPort, properties,
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks, goalService);
        when(skillProvider.findAll()).thenReturn(List.of());
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), eq(3)))
                .thenReturn(AgentResponse.of("Antwort"));

        service.handle(new AgentCommand("Aufgabe", null));

        verify(aiProviderPort).execute(any(AgentCommand.class), any(String.class), eq(3));
    }

    @Test
    void handleIncludesEnabledSkillsInSystemPrompt() {
        ClawAgentProperties properties = new ClawAgentProperties(8, 10);
        SkillProperties skillProperties = new SkillProperties("./skills", List.of("code-review"));
        ClawAgentService service = new ClawAgentService(aiProviderPort, properties, skillProperties,
                skillProvider, sessionService(), pluginHooks, goalService);
        Skill codeReview = new Skill("code-review", "Prueft Pull Requests.", "Pruefe Aenderungen auf Bugs.", "/skills/code-review");
        Skill disabled = new Skill("docs", "Schreibt Doku.", "Erstelle Doku.", "/skills/docs");
        when(skillProvider.findAll()).thenReturn(List.of(disabled, codeReview));
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), eq(8)))
                .thenReturn(AgentResponse.of("Antwort"));

        service.handle(new AgentCommand("Aufgabe", null));

        verify(aiProviderPort).execute(any(AgentCommand.class), argThat(prompt ->
                        prompt.contains("### Skill: code-review")
                                && prompt.contains("Pruefe Aenderungen auf Bugs.")
                                && !prompt.contains("Erstelle Doku.")),
                eq(8));
    }

    @Test
    void handleOmitsBlankSkillDescriptionAndContent() {
        ClawAgentProperties properties = new ClawAgentProperties(8, 10);
        SkillProperties skillProperties = new SkillProperties("./skills", List.of("lean"));
        ClawAgentService service = new ClawAgentService(aiProviderPort, properties, skillProperties,
                skillProvider, sessionService(), pluginHooks, goalService);
        Skill lean = new Skill("lean", "   ", "   ", "/skills/lean");
        when(skillProvider.findAll()).thenReturn(List.of(lean));
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), eq(8)))
                .thenReturn(AgentResponse.of("Antwort"));

        service.handle(new AgentCommand("Aufgabe", null));

        verify(aiProviderPort).execute(any(AgentCommand.class), argThat(prompt ->
                        prompt.contains("### Skill: lean")
                                && !prompt.contains("Beschreibung:")),
                eq(8));
    }

    @Test
    void handleWithoutContextIdDoesNotTouchSession() {
        ClawAgentProperties properties = new ClawAgentProperties(8, 10);
        ClawAgentService service = new ClawAgentService(aiProviderPort, properties,
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks, goalService);
        when(skillProvider.findAll()).thenReturn(List.of());
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), eq(8)))
                .thenReturn(AgentResponse.of("Antwort"));

        AgentResponse result = service.handle(new AgentCommand("Aufgabe", null));

        assertThat(result.sessionId()).isNull();
        verify(sessionStore, never()).findById(any());
    }

    @Test
    void handleWithExistingSessionDoesNotCreateNewOne() {
        ClawAgentProperties properties = new ClawAgentProperties(8, 10);
        ClawAgentService service = new ClawAgentService(aiProviderPort, properties,
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks, goalService);
        Session existing = new Session("s1", "Titel", Instant.now(), Instant.now(), Instant.now());
        when(sessionStore.findById("s1")).thenReturn(Optional.of(existing));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(skillProvider.findAll()).thenReturn(List.of());
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), eq(8)))
                .thenReturn(AgentResponse.of("ok"));

        AgentResponse result = service.handle(new AgentCommand("Aufgabe", "s1"));

        assertThat(result.sessionId()).isEqualTo("s1");
    }

    @Test
    void handleCreatesSessionWhenNotFound() {
        ClawAgentProperties properties = new ClawAgentProperties(8, 10);
        ClawAgentService service = new ClawAgentService(aiProviderPort, properties,
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks, goalService);
        when(sessionStore.findById("new-s")).thenReturn(Optional.empty());
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(skillProvider.findAll()).thenReturn(List.of());
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), eq(8)))
                .thenReturn(AgentResponse.of("ok"));

        AgentResponse result = service.handle(new AgentCommand("Aufgabe", "new-s"));

        assertThat(result.sessionId()).isEqualTo("new-s");
    }

    @Test
    void handleResetClearsOldSessionGoal() {
        SessionService resetService = new SessionService(sessionStore, conversationStore,
                new SessionProperties("daily", 0, 60),
                new CredentialLeakGuard(new GuardrailProperties(false, List.of(), List.of()), null),
                pluginHooks, goalService);
        ClawAgentProperties properties = new ClawAgentProperties(8, 10);
        ClawAgentService service = new ClawAgentService(aiProviderPort, properties,
                new SkillProperties("./skills", List.of()), skillProvider, resetService, pluginHooks, goalService);
        Session stale = new Session("old-id", null,
                Instant.now().minus(2, ChronoUnit.DAYS), Instant.now(), Instant.now());
        when(sessionStore.findById("old-id")).thenReturn(Optional.of(stale));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(skillProvider.findAll()).thenReturn(List.of());
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), eq(8)))
                .thenReturn(AgentResponse.of("ok"));

        AgentResponse result = service.handle(new AgentCommand("Aufgabe", "old-id"));

        verify(goalService).clearGoal("old-id");
        assertThat(result.sessionId()).isNotEqualTo("old-id");
        assertThat(result.sessionId()).isNotBlank();
    }

    private ClawAgentService serviceWithRunHistory() {
        return new ClawAgentService(aiProviderPort, new ClawAgentProperties(8, 10),
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks,
                goalService, auditService, RunBudgetProperties.defaults(), TelemetryPort.noop(), runHistoryService);
    }

    @Test
    void handleRecordsTrajectoryForTurn() {
        ClawAgentService service = serviceWithRunHistory();
        when(runHistoryService.tryStart("turn-1", RunKind.TURN, null, "Aufgabe")).thenReturn(true);
        when(skillProvider.findAll()).thenReturn(List.of());
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), anyInt()))
                .thenReturn(AgentResponse.of("Antwort"));

        AgentResponse response = service.handle(new AgentCommand("Aufgabe", null, null, null, "turn-1"));

        assertThat(response.content()).isEqualTo("Antwort");
        verify(runHistoryService).complete("turn-1", response);
    }

    @Test
    void handleReplaysCompletedRunWithoutCallingProvider() {
        ClawAgentService service = serviceWithRunHistory();
        Instant finished = Instant.parse("2026-12-26T10:00:00Z");
        RunTrajectory completed = new RunTrajectory("turn-done", RunKind.TURN, "s1", RunStatus.COMPLETED,
                finished.minusSeconds(2), finished, "Aufgabe", "Gespeicherte Antwort",
                List.of(new ToolInvocation("calculate", "{}", "4")), 2, new TokenUsage(3, 4), null);
        when(runHistoryService.tryStart("turn-done", RunKind.TURN, "s1", "Aufgabe")).thenReturn(false);
        when(runHistoryService.findById("turn-done")).thenReturn(Optional.of(completed));

        AgentResponse response = service.handle(new AgentCommand("Aufgabe", "s1", null, null, "turn-done"));

        assertThat(response.content()).isEqualTo("Gespeicherte Antwort");
        assertThat(response.toolInvocations()).hasSize(1);
        assertThat(response.sessionId()).isEqualTo("s1");
        verify(aiProviderPort, never()).execute(any(AgentCommand.class), any(String.class), anyInt());
    }

    @Test
    void handleRecognizesInterruptedRunWithoutCallingProvider() {
        ClawAgentService service = serviceWithRunHistory();
        Instant started = Instant.parse("2026-12-26T10:00:00Z");
        RunTrajectory interrupted = new RunTrajectory("turn-int", RunKind.TURN, "s1", RunStatus.INTERRUPTED,
                started, null, "Aufgabe", null, List.of(), 0, TokenUsage.NONE, null);
        when(runHistoryService.tryStart("turn-int", RunKind.TURN, "s1", "Aufgabe")).thenReturn(false);
        when(runHistoryService.findById("turn-int")).thenReturn(Optional.of(interrupted));

        assertThatThrownBy(() -> service.handle(new AgentCommand("Aufgabe", "s1", null, null, "turn-int")))
                .isInstanceOfSatisfying(DuplicateRunException.class, ex -> {
                    assertThat(ex.runId()).isEqualTo("turn-int");
                    assertThat(ex.status()).isEqualTo(RunStatus.INTERRUPTED);
                });
        verify(aiProviderPort, never()).execute(any(AgentCommand.class), any(String.class), anyInt());
    }

    @Test
    void handleMarksRunFailedWhenProviderThrows() {
        ClawAgentService service = serviceWithRunHistory();
        when(runHistoryService.tryStart("turn-fail", RunKind.TURN, null, "Aufgabe")).thenReturn(true);
        when(skillProvider.findAll()).thenReturn(List.of());
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), anyInt()))
                .thenThrow(new RuntimeException("Provider kaputt"));

        AgentCommand command = new AgentCommand("Aufgabe", null, null, null, "turn-fail");
        assertThatThrownBy(() -> service.handle(command))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Provider kaputt");
        verify(runHistoryService).fail("turn-fail", "Provider kaputt");
    }

    @Test
    void handleWithoutResetKeepsSessionGoal() {
        ClawAgentProperties properties = new ClawAgentProperties(8, 10);
        ClawAgentService service = new ClawAgentService(aiProviderPort, properties,
                new SkillProperties("./skills", List.of()), skillProvider, sessionService(), pluginHooks, goalService);
        Session existing = new Session("s1", "Titel", Instant.now(), Instant.now(), Instant.now());
        when(sessionStore.findById("s1")).thenReturn(Optional.of(existing));
        when(sessionStore.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(skillProvider.findAll()).thenReturn(List.of());
        when(aiProviderPort.execute(any(AgentCommand.class), any(String.class), eq(8)))
                .thenReturn(AgentResponse.of("ok"));

        service.handle(new AgentCommand("Aufgabe", "s1"));

        verify(goalService, never()).clearGoal(any());
    }
}
