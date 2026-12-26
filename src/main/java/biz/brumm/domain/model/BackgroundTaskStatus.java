package biz.brumm.domain.model;

/**
 * Status eines Background-Tasks (Hintergrund-Ausführung einer Session, Punkt P4-08).
 * {@code INTERRUPTED} kennzeichnet einen Lauf, der durch einen Gateway-Neustart unterbrochen
 * wurde und nicht erneut ausgeführt wird (P4-30).
 */
public enum BackgroundTaskStatus {

    PENDING,

    RUNNING,

    COMPLETED,

    FAILED,

    INTERRUPTED;

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == INTERRUPTED;
    }
}
