package biz.brumm.domain.model;

/** Ergebnis eines Audit-Ereignisses. */
public enum AuditOutcome {
    /** Aktion war erlaubt oder wurde erfolgreich ausgefuehrt. */
    ALLOWED,
    /** Aktion wurde durch eine Sicherheitsgrenze blockiert. */
    BLOCKED,
    /** Aktion ist fehlgeschlagen (z. B. Validierungs- oder Laufzeitfehler). */
    FAILED
}
