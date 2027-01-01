package biz.brumm.domain.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Dauerhafter Zustellauftrag fuer eine ausgehende Channel-Nachricht (P4-44).
 * <p>
 * Der Auftrag wird vor dem ersten Versand gespeichert und bleibt bis zur
 * erfolgreichen Zustellung oder zum endgueltigen Fehlschlag erhalten. Dadurch
 * ueberleben wartende Nachrichten einen Neustart oder Verbindungsverlust und
 * werden in Eingangsreihenfolge je Channel erneut zugestellt.
 *
 * @param id                 Eindeutige Zustell-ID (zugleich Nachrichten-ID)
 * @param channelId          Ziel-Channel
 * @param content            Bereinigter Text bzw. Caption
 * @param threadId           Thread/Topic-ID (optional)
 * @param sessionId          Zugehoerige JClaw-Session (optional)
 * @param attachment         Medien-Anhang (optional, nur bei Medien-Nachrichten)
 * @param status             Zustellstatus (PENDING, SENT, FAILED)
 * @param attempts           Bisherige Zustellversuche
 * @param nextAttemptAt      Fruehester naechster Versuch (Backoff, optional)
 * @param lastError          Fehler des letzten Versuchs (optional)
 * @param externalMessageId  Externe Nachrichten-ID nach erfolgreicher Zustellung (optional)
 * @param createdAt          Erstellungszeitpunkt
 * @param updatedAt          Zeitpunkt der letzten Aenderung
 * @param deliveredAt        Zustellzeitpunkt (optional)
 */
public record ChannelDelivery(String id, String channelId, String content,
                              String threadId, String sessionId,
                              MediaAttachment attachment,
                              ChannelDelivery.Status status,
                              int attempts, Instant nextAttemptAt,
                              String lastError, String externalMessageId,
                              Instant createdAt, Instant updatedAt, Instant deliveredAt) {

    public enum Status {
        PENDING, SENT, FAILED
    }

    public ChannelDelivery {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Zustell-ID darf nicht leer sein.");
        }
        if (channelId == null || channelId.isBlank()) {
            throw new IllegalArgumentException("Channel-ID darf nicht leer sein.");
        }
        if (content == null) {
            content = "";
        }
        if (status == null) {
            status = Status.PENDING;
        }
        if (attempts < 0) {
            attempts = 0;
        }
        if (lastError == null) {
            lastError = "";
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (updatedAt == null) {
            updatedAt = createdAt;
        }
    }

    /**
     * Erstellt einen neuen wartenden Zustellauftrag.
     */
    public static ChannelDelivery pending(String channelId, String content,
                                          String threadId, String sessionId,
                                          MediaAttachment attachment) {
        Instant now = Instant.now();
        return new ChannelDelivery(UUID.randomUUID().toString(), channelId, content,
                threadId, sessionId, attachment, Status.PENDING,
                0, now, "", null, now, now, null);
    }

    public ChannelDelivery withFailure(int newAttempts, Instant newNextAttemptAt,
                                       String error, Status newStatus, Instant now) {
        return new ChannelDelivery(id, channelId, content, threadId, sessionId, attachment,
                newStatus, newAttempts, newNextAttemptAt, error, externalMessageId,
                createdAt, now, deliveredAt);
    }

    public ChannelDelivery withSent(String newExternalMessageId, Instant now) {
        return new ChannelDelivery(id, channelId, content, threadId, sessionId, attachment,
                Status.SENT, attempts + 1, null, "", newExternalMessageId,
                createdAt, now, now);
    }
}
