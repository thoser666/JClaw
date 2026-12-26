package biz.brumm.domain.service;

import biz.brumm.domain.model.RunStatus;

/**
 * Wird geworfen, wenn ein Lauf mit derselben Run-ID bereits existiert, aber nicht
 * abgeschlossen ist (z. B. vor einem Neustart unterbrochen). Der Aufrufer erkennt den
 * Zustand und startet die Arbeit nicht erneut (P4-30).
 */
public class DuplicateRunException extends RuntimeException {

    private final String runId;
    private final RunStatus status;

    public DuplicateRunException(String runId, RunStatus status) {
        super("Lauf '" + runId + "' existiert bereits mit Status " + status
                + "; keine erneute Ausfuehrung.");
        this.runId = runId;
        this.status = status;
    }

    public String runId() {
        return runId;
    }

    public RunStatus status() {
        return status;
    }
}
