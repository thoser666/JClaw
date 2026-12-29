package biz.brumm.domain.service;

/**
 * Fehler bei einer Freigabe-Operation (nicht gefunden, abgelaufen oder nicht mehr offen).
 *
 * @param notFound true = Anfrage nicht vorhanden (HTTP 404), false = Konflikt (HTTP 409)
 */
public class ToolApprovalException extends RuntimeException {

    private final boolean notFound;

    public ToolApprovalException(String message, boolean notFound) {
        super(message);
        this.notFound = notFound;
    }

    public boolean isNotFound() {
        return notFound;
    }
}
