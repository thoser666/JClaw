package biz.brumm.domain.model;

/** Ergebnis der Integritaetspruefung des Audit-Ledgers. */
public record AuditVerification(boolean valid, long checkedEvents, long firstSequence,
                                long lastSequence, String failure) {

    public static AuditVerification valid(long checkedEvents, long firstSequence, long lastSequence) {
        return new AuditVerification(true, checkedEvents, firstSequence, lastSequence, null);
    }

    public static AuditVerification invalid(long checkedEvents, long firstSequence, long lastSequence,
                                            String failure) {
        return new AuditVerification(false, checkedEvents, firstSequence, lastSequence, failure);
    }
}
