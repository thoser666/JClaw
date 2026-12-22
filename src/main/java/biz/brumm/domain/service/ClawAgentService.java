package biz.brumm.domain.service;

import biz.brumm.config.ClawAgentProperties;
import biz.brumm.config.RunBudgetProperties;
import biz.brumm.config.SkillProperties;
import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.RunBudget;
import biz.brumm.domain.model.Session;
import biz.brumm.domain.model.SessionGoal;
import biz.brumm.domain.model.Skill;
import biz.brumm.domain.port.in.ExecuteTaskUseCase;
import biz.brumm.domain.port.out.AiProviderPort;
import biz.brumm.domain.port.out.PluginHookDispatcher;
import biz.brumm.domain.port.out.SkillProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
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

    @Autowired
    public ClawAgentService(AiProviderPort aiProviderPort, ClawAgentProperties properties,
                            SkillProperties skillProperties, SkillProvider skillProvider,
                            SessionService sessionService, PluginHookDispatcher pluginHooks,
                            GoalService goalService, AuditService auditService,
                            RunBudgetProperties runBudgetProperties) {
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
    }

    @Override
    public AgentResponse handle(AgentCommand command) {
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

            AgentCommand resolvedCommand = new AgentCommand(command.prompt(), resolvedContextId, runBudget);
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
                            "iterations", finalResponse.iterations(),
                            "timestamp", Instant.now().toString()));
            return finalResponse;
        } catch (RunBudgetExceededException e) {
            auditRunBudgetExceeded(sessionId, e);
            throw new RunBudgetExceededException(e, "Agent-Lauf");
        }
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
