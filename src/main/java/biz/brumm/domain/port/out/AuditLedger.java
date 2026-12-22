package biz.brumm.domain.port.out;

import biz.brumm.domain.model.AuditAnchor;
import biz.brumm.domain.model.AuditDraft;
import biz.brumm.domain.model.AuditEvent;
import biz.brumm.domain.model.AuditPage;
import biz.brumm.domain.model.AuditQuery;

import java.time.Instant;
import java.util.List;

/** Persistenz-Port des manipulationserkennbaren Audit-Ledgers. */
public interface AuditLedger {

    /** Haengt ein Ereignis atomar an die Kette an (Sequenz und Hash werden im Ledger vergeben). */
    AuditEvent append(AuditDraft draft);

    /** Liefert eine gefilterte, paginierte Seite (neueste zuerst). */
    AuditPage query(AuditQuery query);

    /** Liefert alle Ereignisse in Sequenzreihenfolge (fuer die Verifikation). */
    List<AuditEvent> findAllOrdered();

    /** Aktueller Anchor (Kettenende und Retention-Grenze). */
    AuditAnchor anchor();

    /** Liefert bis zu {@code limit} Ereignisse aelter als {@code cutoff}, aelteste zuerst. */
    List<AuditEvent> findExpired(Instant cutoff, int limit);

    /** Entfernt das Praefix bis einschliesslich {@code sequence} und aktualisiert die Retention-Grenze. */
    void pruneThrough(long sequence, String expectedHash);
}
