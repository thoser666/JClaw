package biz.brumm.domain.model;

import java.time.Instant;

/**
 * Ein Befehl, der an ein Browser-Relay gesendet wird (P4-11).
 *
 * @param id          Eindeutige Befehls-ID
 * @param relayId     Ziel-Relay-ID
 * @param action      Aktion (z. B. "openUrl", "clickElement", "readPage", "executeScript")
 * @param payload     JSON-Payload für die Aktion
 * @param status      Befehls-Status (PENDING, SENT, COMPLETED, FAILED)
 * @param createdAt   Erstellungszeitpunkt
 * @param result      Ergebnis der Aktion (optional, erst nach COMPLETED/FAILED gefüllt)
 */
public record BrowserCommand(String id, String relayId,
                              String action, String payload,
                              BrowserCommand.Status status,
                              Instant createdAt, String result) {

    public enum Status {
        PENDING, SENT, COMPLETED, FAILED
    }

    public BrowserCommand {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Befehls-ID erforderlich.");
        if (relayId == null || relayId.isBlank()) throw new IllegalArgumentException("Relay-ID erforderlich.");
        if (action == null || action.isBlank()) throw new IllegalArgumentException("Aktion erforderlich.");
        if (status == null) status = Status.PENDING;
        if (createdAt == null) createdAt = Instant.now();
        if (result == null) result = "";
    }

    /**
     * Liefert eine Kopie mit neuem Status.
     */
    public BrowserCommand withStatus(Status newStatus) {
        return new BrowserCommand(id, relayId, action, payload, newStatus, createdAt, result);
    }

    /**
     * Liefert eine Kopie mit gesetztem Ergebnis.
     */
    public BrowserCommand withResult(String result) {
        return new BrowserCommand(id, relayId, action, payload, status, createdAt,
                result == null ? "" : result);
    }
}