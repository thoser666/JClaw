package biz.brumm.domain.model;

import java.time.Instant;
import java.util.Map;

/** Noch nicht angehaengtes Audit-Ereignis (Eingabe fuer das Ledger). */
public record AuditDraft(Instant timestamp, String actor, String sessionId, String eventType,
                         String target, AuditOutcome outcome, Map<String, String> metadata) {

    public AuditDraft {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}
