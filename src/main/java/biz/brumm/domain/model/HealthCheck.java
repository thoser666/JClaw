package biz.brumm.domain.model;

/**
 * Ergebnis einer einzelnen Zustands-Pruefung (Datenbank, Modell, ...).
 *
 * @param component Name des geprueften Teils, z. B. {@code database} oder {@code model}
 * @param healthy   {@code true}, wenn der Teil benutzbar ist
 * @param detail    kurze, menschenlesbare Begruendung
 */
public record HealthCheck(String component, boolean healthy, String detail) {

    public HealthCheck {
        if (detail == null) {
            detail = "";
        }
    }

    public static HealthCheck up(String component, String detail) {
        return new HealthCheck(component, true, detail);
    }

    public static HealthCheck down(String component, String detail) {
        return new HealthCheck(component, false, detail);
    }
}
