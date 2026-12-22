package biz.brumm.domain.model;

public record AgentCommand(String prompt, String contextId, RunBudget budget) {

    public AgentCommand(String prompt, String contextId) {
        this(prompt, contextId, null);
    }

    public AgentCommand {
        if (prompt == null || prompt.isBlank()) {
            throw new IllegalArgumentException("Prompt darf nicht leer sein.");
        }
    }
}