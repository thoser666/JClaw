package biz.brumm.domain.model;

public record AgentCommand(String prompt, String contextId, RunBudget budget, CallerContext caller) {

    public AgentCommand(String prompt, String contextId) {
        this(prompt, contextId, null, null);
    }

    public AgentCommand(String prompt, String contextId, RunBudget budget) {
        this(prompt, contextId, budget, null);
    }

    public AgentCommand {
        if (prompt == null || prompt.isBlank()) {
            throw new IllegalArgumentException("Prompt darf nicht leer sein.");
        }
    }
}