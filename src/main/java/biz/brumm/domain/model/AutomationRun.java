package biz.brumm.domain.model;

import java.time.Instant;

/**
 * Dauerhafter Anspruch (Claim) auf die Ausfuehrung einer Automation (P4-30). Der Schluessel
 * macht geplante Cron-Laeufe und Follow-up-Zustellungen idempotent: Nach einem Neustart
 * wird ein vorhandener Claim wiedererkannt und die Arbeit nicht erneut ausgefuehrt.
 *
 * @param runKey      Eindeutiger Idempotenzschluessel (z. B. {@code cron:<jobId>:<zeitpunkt>})
 * @param kind        Art der Automation
 * @param refId       Referenz auf Job oder Follow-up
 * @param status      Status des Anspruchs
 * @param startedAt   Zeitpunkt der Uebernahme
 * @param finishedAt  Endzeitpunkt (null solange RUNNING)
 */
public record AutomationRun(String runKey, RunKind kind, String refId, RunStatus status,
                            Instant startedAt, Instant finishedAt) {

    public AutomationRun {
        if (runKey == null || runKey.isBlank()) {
            throw new IllegalArgumentException("Automation-Run-Key darf nicht leer sein.");
        }
        if (kind == null) {
            throw new IllegalArgumentException("Automation-Art darf nicht null sein.");
        }
        if (refId == null || refId.isBlank()) {
            throw new IllegalArgumentException("Automation-Referenz darf nicht leer sein.");
        }
        if (status == null) {
            throw new IllegalArgumentException("Automation-Status darf nicht null sein.");
        }
        if (startedAt == null) {
            throw new IllegalArgumentException("Automation-Startzeit darf nicht null sein.");
        }
    }
}
