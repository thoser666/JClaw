package biz.brumm.domain.service;

import biz.brumm.config.ClawAgentProperties;
import biz.brumm.config.RunBudgetProperties;
import biz.brumm.config.SkillProperties;
import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.RunBudget;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.model.RunTrajectory;
import biz.brumm.domain.model.Session;
import biz.brumm.domain.model.SessionGoal;
import biz.brumm.domain.model.Skill;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.port.in.ExecuteTaskUseCase;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.PluginHookDispatcher;
import biz.brumm.domain.port.out.SkillProvider;
import biz.brumm.domain.port.out.TelemetryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class ClawAgentService implements ExecuteTaskUseCase {

    private static final Logger log = LoggerFactory.getLogger(ClawAgentService.class);
    private static final String AGENT_NAME = "jclaw";
    private static final String META_AGENT = "agent";
    private static final String META_SESSION_ID = "sessionId";
    private static final String META_ITERATIONS = "iterations";
    private static final String ATTR_OUTCOME = "outcome";
    private static final String ATTR_DURATION = "duration.ms";
    private static final String TOKENS_PROMPT = "tokens.prompt";
    private static final String TOKENS_COMPLETION = "tokens.completion";
    private static final String TOKENS_TOTAL = "tokens.total";
    private static final String CONTENT_PROMPT = "content.prompt";
    private static final String CONTENT_COMPLETION = "content.completion";
    private static final String AGENT_RUN_EVENT = "agent.run";
    private static final String SUCCESS = "success";

    private static final String BASE_SYSTEM_PROMPT = """
            Du bist JClaw, ein autonomer und hochgradig strukturierter Software-Agent.
            Du kannst Werkzeuge verwenden, um Aufgaben zu lösen. Rufe ein Werkzeug nur auf,
            wenn es zur Beantwortung der Anfrage notwendig ist, und verarbeite dessen Ergebnis.
            Gib eine präzise, direkte Antwort ohne Floskeln.
            """;

    private final AiProviderPort aiProviderPort;
    private final ClawAgentProperties properties;
    private final SkillProperties skillProperties;
    private final SkillProvider skillProvider;
    private final SessionService sessionService;
    private final PluginHookDispatcher pluginHooks;
    private final GoalService goalService;
    private final AuditService auditService;
    private final RunBudgetProperties runBudgetProperties;
    private final TelemetryPort telemetry;
    private final RunHistoryService runHistoryService;

    public ClawAgentService(AiProviderPort aiProviderPort, ClawAgentProperties properties,
                            SkillProperties skillProperties, SkillProvider skillProvider,
                            SessionService sessionService, PluginHookDispatcher pluginHooks,
                            GoalService goalService) {
        this(aiProviderPort, properties, skillProperties, skillProvider, sessionService,
                pluginHooks, goalService, null, RunBudgetProperties.defaults());
    }

    public ClawAgentService(AiProviderPort aiProviderPort, ClawAgentProperties properties,
                            SkillProperties skillProperties, SkillProvider skillProvider,
                            SessionService sessionService, PluginHookDispatcher pluginHooks,
                            GoalService goalService, AuditService auditService) {
        this(aiProviderPort, properties, skillProperties, skillProvider, sessionService,
                pluginHooks, goalService, auditService, RunBudgetProperties.defaults());
    }

    public ClawAgentService(AiProviderPort aiProviderPort, ClawAgentProperties properties,
                            SkillProperties skillProperties, SkillProvider skillProvider,
                            SessionService sessionService, PluginHookDispatcher pluginHooks,
                            GoalService goalService, AuditService auditService,
                            RunBudgetProperties runBudgetProperties) {
        this(aiProviderPort, properties, skillProperties, skillProvider, sessionService,
                pluginHooks, goalService, auditService, runBudgetProperties, TelemetryPort.noop());
    }

    public ClawAgentService(AiProviderPort aiProviderPort, ClawAgentProperties properties,
                            SkillProperties skillProperties, SkillProvider skillProvider,
                            SessionService sessionService, PluginHookDispatcher pluginHooks,
                            GoalService goalService, AuditService auditService,
                            RunBudgetProperties runBudgetProperties, TelemetryPort telemetry) {
        this(aiProviderPort, properties, skillProperties, skillProvider, sessionService, pluginHooks,
                goalService, auditService, runBudgetProperties, telemetry, null);
    }

    @Autowired
    public ClawAgentService(AiProviderPort aiProviderPort, ClawAgentProperties properties,
                            SkillProperties skillProperties, SkillProvider skillProvider,
                            SessionService sessionService, PluginHookDispatcher pluginHooks,
                            GoalService goalService, AuditService auditService,
                            RunBudgetProperties runBudgetProperties, TelemetryPort telemetry,
                            RunHistoryService runHistoryService) {
        this.aiProviderPort = aiProviderPort;
        this.properties = properties;
        this.skillProperties = skillProperties;
        this.skillProvider = skillProvider;
        this.sessionService = sessionService;
        this.pluginHooks = pluginHooks;
        this.goalService = goalService;
        this.auditService = auditService;
        this.runBudgetProperties = runBudgetProperties == null
                ? RunBudgetProperties.defaults() : runBudgetProperties;
        this.telemetry = telemetry == null ? TelemetryPort.noop() : telemetry;
        this.runHistoryService = runHistoryService;
    }

    @Override
    public AgentResponse handle(AgentCommand command) {
        CallerContext caller = command.caller() != null
                ? command.caller() : CallerContextHolder.currentOrDefault();
        String runId = command.runId() == null ? UUID.randomUUID().toString() : command.runId();
        RunKind kind = command.kind() == null ? RunKind.TURN : command.kind();
        RunTracking tracking = beginRun(command, runId, kind, this.runHistoryService);
        if (tracking.replay() != null) {
            return tracking.replay();
        }
        try (var _ = CallerContextHolder.activate(caller)) {
            try {
                AgentResponse response = handleWithCaller(command, caller);
                if (tracking.tracked()) {
                    completeRun(tracking.history(), tracking.runId(), response);
                }
                return response;
            } catch (RuntimeException e) {
                if (tracking.tracked()) {
                    failRun(tracking.history(), tracking.runId(), e);
                }
                throw e;
            }
        }
    }

    private RunTracking beginRun(AgentCommand command, String runId, RunKind kind, RunHistoryService history) {
        if (history == null) {
            return RunTracking.UNTRACKED;
        }
        try {
            if (history.tryStart(runId, kind, command.contextId(), command.prompt())) {
                return new RunTracking(history, runId, true, null);
            }
            return recognizeExistingRun(history, runId);
        } catch (DuplicateRunException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Run-History nicht verfuegbar; Lauf '{}' laeuft ohne Trajektorie weiter: {}",
                    runId, e.getMessage());
            return RunTracking.UNTRACKED;
        }
    }

    private RunTracking recognizeExistingRun(RunHistoryService history, String runId) {
        RunTrajectory existing = history.findById(runId).orElse(null);
        if (existing != null && existing.status() == RunStatus.COMPLETED) {
            log.info("Lauf '{}' ist bereits abgeschlossen; gespeicherte Antwort wird wiedererkannt.", runId);
            return new RunTracking(history, runId, false, existing.toAgentResponse());
        }
        RunStatus status = existing == null ? RunStatus.RUNNING : existing.status();
        throw new DuplicateRunException(runId, status);
    }

    private record RunTracking(RunHistoryService history, String runId, boolean tracked, AgentResponse replay) {

        static final RunTracking UNTRACKED = new RunTracking(null, null, false, null);
    }

    private void completeRun(RunHistoryService history, String runId, AgentResponse response) {
        try {
            history.complete(runId, response);
        } catch (RuntimeException e) {
            log.warn("Run-History fuer Lauf '{}' konnte nicht abgeschlossen werden: {}", runId, e.getMessage());
        }
    }

    private void failRun(RunHistoryService history, String runId, Throwable error) {
        try {
            history.fail(runId, error.getMessage());
        } catch (RuntimeException e) {
            log.warn("Run-History fuer Lauf '{}' konnte nicht als FAILED markiert werden: {}", runId, e.getMessage());
        }
    }

    private AgentResponse handleWithCaller(AgentCommand command, CallerContext caller) {
        long start = System.nanoTime();
        TelemetryPort.SpanHandle span = telemetry.startAgentRun();
        String outcome = SUCCESS;
        AgentResponse response = null;
        try {
            response = handleRun(command, caller);
            if (response.iterations() == 0) {
                outcome = "blocked";
            }
            return response;
        } catch (RunBudgetExceededException e) {
            outcome = "budget";
            span.setError(e);
            throw e;
        } catch (RuntimeException | Error e) {
            outcome = "error";
            span.setError(e);
            throw e;
        } finally {
            finishAgentRun(span, start, outcome, response, command);
        }
    }

    private AgentResponse handleRun(AgentCommand command, CallerContext caller) {
        RunBudget runBudget = runBudgetProperties.newBudget();
        String effectiveContextId = command.contextId();
        String sessionId = null;
        long sessionTokens = 0;

        if (effectiveContextId != null && !effectiveContextId.isBlank()) {
            Session session = sessionService.findSession(effectiveContextId).orElse(null);
            if (session != null && sessionService.shouldReset(session)) {
                sessionService.clearSessionGoal(effectiveContextId);
                effectiveContextId = UUID.randomUUID().toString();
                log.info("Session-Reset: neue Session-ID '{}'.", effectiveContextId);
                session = null;
            }
            if (session == null) {
                session = sessionService.createSession(effectiveContextId);
            }
            sessionId = session.sessionId();
            sessionTokens = session.totalTokens();
        }

        Optional<AgentResponse> budgetBlock = budgetBlockResponse(sessionId, sessionTokens);
        if (budgetBlock.isPresent()) {
            return budgetBlock.get();
        }

        String resolvedContextId = effectiveContextId;
        try {
            // before_agent_run (OpenClaw): blockbarer Hook vor der eigentlichen Verarbeitung.
            // Blockiert, liefert der Agent eine Antwort ohne den Provider zu rufen.
            PluginHookDispatcher.HookOutcome runDecision = pluginHooks.dispatch("before_agent_run",
                    Map.of(META_AGENT, AGENT_NAME, "task", command.prompt(),
                            META_SESSION_ID, sessionId == null ? "" : sessionId));
            if (runDecision.blocked()) {
                log.warn("Agent-Ausführung blockiert durch before_agent_run-Hook: {}", runDecision.message());
                return AgentResponse.blocked("Agent-Ausführung blockiert durch Plugin-Hook: " + runDecision.message());
            }

            AgentCommand resolvedCommand = new AgentCommand(command.prompt(), resolvedContextId, runBudget, caller);
            AgentResponse rawResponse = aiProviderPort.execute(resolvedCommand, buildSystemPrompt(),
                    properties.maxIterations());

            // before_agent_finalize (OpenClaw): beobachtet vor dem Zusammenbau der finalen
            // Antwort (Katalog-Registrierung, JClaw emittiert die Stage ohne Block-Auswertung).
            pluginHooks.dispatch("before_agent_finalize",
                    Map.of(META_AGENT, AGENT_NAME, META_SESSION_ID, sessionId == null ? "" : sessionId));

            AgentResponse finalResponse = sessionId == null
                    ? rawResponse
                    : recordSessionTurn(sessionId, sessionTokens, command.prompt(), rawResponse);

            // agent_end (OpenClaw): beobachtet nach Abschluss des Agent-Laufs.
            pluginHooks.dispatch("agent_end",
                    Map.of(META_AGENT, AGENT_NAME, META_SESSION_ID, sessionId == null ? "" : sessionId,
                            META_ITERATIONS, finalResponse.iterations(),
                            "timestamp", Instant.now().toString()));
            return finalResponse;
        } catch (RunBudgetExceededException e) {
            auditRunBudgetExceeded(sessionId, e);
            throw new RunBudgetExceededException(e, "Agent-Lauf");
        }
    }

    private void finishAgentRun(TelemetryPort.SpanHandle span, long startNanos, String outcome,
                                AgentResponse response, AgentCommand command) {
        int iterations = response == null ? 0 : response.iterations();
        TokenUsage usage = response == null ? TokenUsage.NONE : response.usage();
        long elapsed = System.nanoTime() - startNanos;
        String prompt = command == null ? null : command.prompt();
        String completion = response == null ? null : response.content();
        span.setAttribute(ATTR_OUTCOME, outcome);
        span.setAttribute(META_ITERATIONS, iterations);
        span.setAttribute(TOKENS_PROMPT, usage.promptTokens());
        span.setAttribute(TOKENS_COMPLETION, usage.completionTokens());
        span.setAttribute(TOKENS_TOTAL, usage.totalTokens());
        span.setContent(CONTENT_PROMPT, prompt);
        span.setContent(CONTENT_COMPLETION, completion);
        telemetry.recordAgentRun(outcome, elapsed, iterations, usage);
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put(ATTR_OUTCOME, outcome);
        attrs.put(META_ITERATIONS, iterations);
        attrs.put(ATTR_DURATION, elapsed / 1_000_000.0);
        attrs.put(TOKENS_PROMPT, usage.promptTokens());
        attrs.put(TOKENS_COMPLETION, usage.completionTokens());
        attrs.put(TOKENS_TOTAL, usage.totalTokens());
        Map<String, String> content = new LinkedHashMap<>();
        if (prompt != null) {
            content.put(CONTENT_PROMPT, prompt);
        }
        if (completion != null) {
            content.put(CONTENT_COMPLETION, completion);
        }
        TelemetryPort.LogLevel level = SUCCESS.equals(outcome)
                ? TelemetryPort.LogLevel.INFO : TelemetryPort.LogLevel.WARN;
        telemetry.logEvent(level, AGENT_RUN_EVENT, attrs, content);
        span.end();
    }

    private void auditRunBudgetExceeded(String sessionId, RunBudgetExceededException e) {
        if (auditService == null) {
            return;
        }
        auditService.recordBestEffort(AuditEventTypes.AGENT_BUDGET_EXCEEDED, AuditOutcome.BLOCKED,
                AuditService.SYSTEM_ACTOR, sessionId, "run",
                Map.of("budgetType", e.kind().name(),
                        "limit", String.valueOf(e.limit()),
                        "used", String.valueOf(e.used())));
    }

    /**
     * Prüft das Token-Budget des Session-Ziels vor dem Lauf. Ist es erreicht, wird ein noch
     * aktives Ziel auf {@code budget_limited} gesetzt und die Block-Antwort geliefert.
     */
    private Optional<AgentResponse> budgetBlockResponse(String sessionId, long sessionTokens) {
        if (sessionId == null) {
            return Optional.empty();
        }
        Optional<SessionGoal> limitingGoal = goalService.enforceTokenBudget(sessionId, sessionTokens);
        if (limitingGoal.isEmpty()) {
            return Optional.empty();
        }
        long budget = limitingGoal.get().tokenBudget();
        log.warn("Agent-Lauf für Session '{}' blockiert: Token-Budget des Ziels erreicht ({} von {} Tokens).",
                sessionId, sessionTokens, budget);
        if (auditService != null) {
            auditService.recordBestEffort(AuditEventTypes.AGENT_BUDGET_EXCEEDED, AuditOutcome.BLOCKED,
                    AuditService.SYSTEM_ACTOR, sessionId, "session:" + sessionId,
                    Map.of("tokensUsed", String.valueOf(sessionTokens),
                            "tokenBudget", String.valueOf(budget)));
        }
        return Optional.of(new AgentResponse("Token-Budget des Ziels erreicht (" + sessionTokens + " von " + budget
                + " Tokens verbraucht). Lauf ohne Modellaufruf abgebrochen.",
                Instant.now(), List.of(), 0, sessionId));
    }

    /** Baut die Antwort mit Session-Bezug, summiert den Verbrauch und setzt das Budget durch. */
    private AgentResponse recordSessionTurn(String sessionId, long tokensBefore, String prompt, AgentResponse response) {
        sessionService.touchSession(sessionId, prompt);
        // Der Verbrauch eines Turns geht sonst mit der Antwort verloren: pro Session aufsummieren.
        sessionService.recordUsage(sessionId, response.usage());
        long usedTokens = tokensBefore + response.usage().totalTokens();
        Optional<SessionGoal> limitedGoal = goalService.enforceTokenBudget(sessionId, usedTokens);
        if (limitedGoal.isPresent()) {
            log.warn("Token-Budget des Ziels für Session '{}' erreicht: {} von {} Tokens. "
                            + "Ziel auf budget_limited gesetzt; weitere Läufe werden blockiert.",
                    sessionId, usedTokens, limitedGoal.get().tokenBudget());
        }
        return new AgentResponse(response.content(), response.timestamp(), response.toolInvocations(),
                response.iterations(), sessionId, response.usage());
    }

    private String buildSystemPrompt() {
        List<Skill> enabledSkills = skillProvider.findAll().stream()
                .filter(skill -> skillProperties.enabled().contains(skill.name()))
                .toList();

        if (enabledSkills.isEmpty()) {
            return BASE_SYSTEM_PROMPT;
        }

        StringBuilder prompt = new StringBuilder(BASE_SYSTEM_PROMPT);
        prompt.append("""
                
                
                Die folgenden Skills stehen zur Verfügung. Nutze sie, wenn sie zur Lösung der Aufgabe beitragen:
                """);
        for (Skill skill : enabledSkills) {
            prompt.append("\n### Skill: ").append(skill.name()).append('\n');
            if (!skill.description().isBlank()) {
                prompt.append("Beschreibung: ").append(skill.description()).append('\n');
            }
            if (!skill.content().isBlank()) {
                prompt.append(skill.content()).append('\n');
            }
        }
        return prompt.toString();
    }
}
