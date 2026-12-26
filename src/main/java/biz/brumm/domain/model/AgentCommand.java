package biz.brumm.domain.model;

public record AgentCommand(String prompt, String contextId, RunBudget budget, CallerContext caller,
                           String runId, RunKind kind) {

    public AgentCommand(String prompt, String contextId) {
        this(prompt, contextId, null, null, null, null);
    }

    public AgentCommand(String prompt, String contextId, RunBudget budget) {
        this(prompt, contextId, budget, null, null, null);
    }

    public AgentCommand(String prompt, String contextId, RunBudget budget, CallerContext caller) {
        this(prompt, contextId, budget, caller, null, null);
    }

    public AgentCommand(String prompt, String contextId, RunBudget budget, CallerContext caller, String runId) {
        this(prompt, contextId, budget, caller, runId, null);
    }

    public AgentCommand {
        if (prompt == null || prompt.isBlank()) {
            throw new IllegalArgumentException("Prompt darf nicht leer sein.");
        }
        if (runId != null && runId.isBlank()) {
            throw new IllegalArgumentException("Run-ID darf nicht leer sein.");
        }
    }
}
