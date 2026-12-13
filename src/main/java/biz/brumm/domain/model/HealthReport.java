package biz.brumm.domain.model;

import java.time.Instant;
import java.util.List;

/**
 * Gesamtzustand der Anwendung fuer Readiness-Pruefungen.
 *
 * @param ready     {@code true}, wenn alle Teile gesund sind
 * @param checks    Einzelergebnisse in Pruefreihenfolge
 * @param checkedAt Zeitpunkt der Pruefung
 */
public record HealthReport(boolean ready, List<HealthCheck> checks, Instant checkedAt) {

    public HealthReport {
        checks = List.copyOf(checks);
    }

    public static HealthReport of(List<HealthCheck> checks, Instant checkedAt) {
        return new HealthReport(checks.stream().allMatch(HealthCheck::healthy), checks, checkedAt);
    }
}
