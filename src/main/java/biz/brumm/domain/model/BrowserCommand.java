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
 * @param leaseExpiresAt Ablaufzeitpunkt der SENT-Lease (optional)
 */
public record BrowserCommand(String id, String relayId,
                              String action, String payload,
                              BrowserCommand.Status status,
                              Instant createdAt, String result,
                              Instant leaseExpiresAt) {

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

    public BrowserCommand(String id, String relayId, String action, String payload,
                          BrowserCommand.Status status, Instant createdAt, String result) {
        this(id, relayId, action, payload, status, createdAt, result, null);
    }

    /**
     * Liefert eine Kopie mit neuem Status.
     */
    public BrowserCommand withStatus(Status newStatus) {
        return new BrowserCommand(id, relayId, action, payload, newStatus, createdAt, result, null);
    }

    /**
     * Liefert eine Kopie mit gesetztem Ergebnis.
     */
    public BrowserCommand withResult(String result) {
        return new BrowserCommand(id, relayId, action, payload, status, createdAt,
                result == null ? "" : result, null);
    }

    /**
     * Markiert den Befehl als abgeholt und setzt die Lease.
     */
    public BrowserCommand withSent(Instant expiresAt) {
        return new BrowserCommand(id, relayId, action, payload, Status.SENT, createdAt, "", expiresAt);
    }

    /**
     * Setzt den Befehl fuer einen erneuten Versuch zurueck in die Warteschlange.
     */
    public BrowserCommand withRequeued() {
        return new BrowserCommand(id, relayId, action, payload, Status.PENDING, createdAt, "", null);
    }
}