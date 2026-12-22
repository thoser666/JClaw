package biz.brumm.domain.service;

import biz.brumm.domain.model.RunBudgetKind;

/**
 * Ein Agent-Lauf hat sein Laufzeit-Budget ueberschritten.
 * <p>
 * Der Fehler ist vom Iterationslimit ({@link AgentLoopLimitExceededException}) und von
 * Hook-Blockaden unterscheidbar: Typ, Budgetart, Limit und Verbrauch sind Teil der Ausnahme.
 */
public class RunBudgetExceededException extends RuntimeException {

    private final RunBudgetKind kind;
    private final long limit;
    private final long used;

    public RunBudgetExceededException(RunBudgetKind kind, long limit, long used) {
        super("Lauf-Budget erreicht (" + kind + "): " + detail(kind, limit, used));
        this.kind = kind;
        this.limit = limit;
        this.used = used;
    }

    /** Rethrow mit Kontext, ohne Budgetart, Limit und Verbrauch zu verlieren. */
    public RunBudgetExceededException(RunBudgetExceededException cause, String context) {
        super(context + ": " + cause.getMessage(), cause);
        this.kind = cause.kind;
        this.limit = cause.limit;
        this.used = cause.used;
    }

    public RunBudgetKind kind() {
        return kind;
    }

    public long limit() {
        return limit;
    }

    public long used() {
        return used;
    }

    private static String detail(RunBudgetKind kind, long limit, long used) {
        return switch (kind) {
            case DURATION -> "Zeitlimit erreicht: " + used + " ms von " + limit + " ms.";
            case TOOL_CALLS -> "Tool-Limit erreicht: " + used + " von " + limit + " Tool-Aufrufen verbraucht.";
            case TOKENS -> "Token-Limit erreicht: " + used + " von " + limit + " Tokens verbraucht.";
        };
    }
}
