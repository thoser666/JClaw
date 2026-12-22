package biz.brumm.domain.model;

import java.time.Instant;
import java.util.Map;

/** Persistiertes Audit-Ereignis mit Hash-Ketten-Bindung an den Vorgaenger. */
public record AuditEvent(long sequence, Instant timestamp, String actor, String sessionId,
                         String eventType, String target, AuditOutcome outcome,
                         String metadataJson, String prevHash, String entryHash) {

    public AuditEvent {
        metadataJson = metadataJson == null ? "{}" : metadataJson;
    }

    public AuditEvent(long sequence, Instant timestamp, String actor, String sessionId,
                      String eventType, String target, AuditOutcome outcome,
                      Map<String, String> metadata, String prevHash, String entryHash) {
        this(sequence, timestamp, actor, sessionId, eventType, target, outcome,
                AuditMetadataJson.write(metadata), prevHash, entryHash);
    }

    /** Dekodierte Metadaten (flache String-Map). */
    public Map<String, String> metadata() {
        return AuditMetadataJson.parse(metadataJson);
    }
}
