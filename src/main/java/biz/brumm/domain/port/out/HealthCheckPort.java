package biz.brumm.domain.port.out;

import biz.brumm.domain.model.HealthCheck;

/**
 * Prueft einen Teil der Anwendung auf Benutzbarkeit (Datenbank, Modell, ...).
 * <p>
 * Die Implementierungen duerfen blockieren, aber nur kurz: der Endpoint fragt sie bei
 * jedem Readiness-Aufruf, deshalb begrenzen sie ihre eigenen Zeitlimits.
 */
public interface HealthCheckPort {

    /** Name des geprueften Teils, z. B. {@code database} oder {@code model}. */
    String component();

    /** Fuehrt die Pruefung aus und liefert das Ergebnis. Exceptions behandelt der Aufrufer. */
    HealthCheck check();
}
