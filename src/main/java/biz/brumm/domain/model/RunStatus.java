package biz.brumm.domain.model;

/**
 * Lebenszyklus eines Laufs oder Automations-Claims (P4-27/P4-30).
 */
public enum RunStatus {

    RUNNING,

    COMPLETED,

    FAILED,

    INTERRUPTED;

    public boolean isTerminal() {
        return this != RUNNING;
    }
}
