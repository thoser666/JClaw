package biz.brumm.domain.model;

import java.time.Instant;

/**
 * Ein Befehl für die Computer-Use-Steuerung (P4-12).
 *
 * @param id          Eindeutige Befehls-ID
 * @param sessionId   Zugehörige Session
 * @param action      Aktion (z. B. "screenshot", "click", "type", "hotkey", "scroll")
 * @param x           X-Koordinate (optional, bei click/scroll/hotkey mit Position)
 * @param y           Y-Koordinate (optional, bei click/scroll/hotkey mit Position)
 * @param text        Zu eingebender Text (bei type/hotkey mit Tasten)
 * @param scrollX     Scroll-Richtung X (bei scroll)
 * @param scrollY     Scroll-Richtung Y (bei scroll)
 * @param status      Befehls-Status (PENDING, SENT, COMPLETED, FAILED)
 * @param result      Ergebnis der Aktion (optional)
 * @param createdAt   Erstellungszeitpunkt
 */
public record ComputerUseCommand(String id, String sessionId,
                                  String action, Integer x, Integer y,
                                  String text, Integer scrollX, Integer scrollY,
                                  ComputerUseCommand.Status status,
                                  String result, Instant createdAt) {

    public enum Status {
        PENDING, SENT, COMPLETED, FAILED
    }

    public ComputerUseCommand {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Befehls-ID erforderlich.");
        if (sessionId == null || sessionId.isBlank()) throw new IllegalArgumentException("Session-ID erforderlich.");
        if (action == null || action.isBlank()) throw new IllegalArgumentException("Aktion erforderlich.");
        if (status == null) status = Status.PENDING;
        if (createdAt == null) createdAt = Instant.now();
        if (result == null) result = "";
    }

    /**
     * Liefert eine Kopie mit neuem Status.
     */
    public ComputerUseCommand withStatus(Status newStatus) {
        return new ComputerUseCommand(id, sessionId, action, x, y, text, scrollX, scrollY,
                newStatus, result, createdAt);
    }

    /**
     * Liefert eine Kopie mit gesetztem Ergebnis.
     */
    public ComputerUseCommand withResult(String result) {
        return new ComputerUseCommand(id, sessionId, action, x, y, text, scrollX, scrollY,
                status, result == null ? "" : result, createdAt);
    }
}