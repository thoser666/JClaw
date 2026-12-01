package biz.brumm.domain.model;

import java.time.Instant;

/**
 * Ein verbundenes Browser-Relay (P4-11 Browser-Steuerung).
 * <p>
 * Eine Chrome-Extension meldet sich bei diesem Relay an, um Befehle des
 * JClaw-Gateways entgegenzuführen (z. B. „Öffne URL", „Klicke Element",
 * „Lese Seiteninhalt") und Ergebnisse zurückzusenden. Das Gateway steuert
 * den Browser also *ohne* selbst laufen zu müssen — die Extension weckt
 * das lokale Relay bei Bedarf.
 *
 * @param id             Eindeutige Relay-ID
 * @param extensionId    Chrome-Extension-ID (optional)
 * @param status         Relay-Status (CONNECTED, IDLE, BUSY, DISCONNECTED)
 * @param lastHeartbeat  Letzter Heartbeat-Zeitstempel
 * @param pendingCommands Anzahl ausstehender Befehle
 * @param createdAt      Verbindungszeitpunkt
 */
public record BrowserRelay(String id, String extensionId,
                            BrowserRelay.Status status,
                            Instant lastHeartbeat,
                            int pendingCommands,
                            Instant createdAt) {

    public enum Status {
        CONNECTED, IDLE, BUSY, DISCONNECTED
    }

    public BrowserRelay {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Relay-ID erforderlich.");
        if (status == null) status = Status.CONNECTED;
        if (lastHeartbeat == null) lastHeartbeat = Instant.now();
        if (createdAt == null) createdAt = Instant.now();
    }

    /**
     * Liefert eine Kopie mit aktualisiertem Heartbeat.
     */
    public BrowserRelay withHeartbeat() {
        return new BrowserRelay(id, extensionId, status, Instant.now(), pendingCommands, createdAt);
    }

    /**
     * Liefert eine Kopie mit neuem Status und zurückgesetztem Befehlszähler.
     */
    public BrowserRelay withStatus(Status newStatus) {
        return new BrowserRelay(id, extensionId, newStatus, lastHeartbeat, 0, createdAt);
    }

    /**
     * Liefert eine Kopie mit inkrementiertem Befehlszähler.
     */
    public BrowserRelay withCommandAdded() {
        return new BrowserRelay(id, extensionId, Status.BUSY, lastHeartbeat,
                pendingCommands + 1, createdAt);
    }

    /**
     * Liefert eine Kopie mit dekrementiertem Befehlszähler.
     */
    public BrowserRelay withCommandRemoved() {
        int next = Math.max(0, pendingCommands - 1);
        return new BrowserRelay(id, extensionId,
                next == 0 ? Status.IDLE : Status.BUSY,
                lastHeartbeat, next, createdAt);
    }
}