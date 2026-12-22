package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Konfiguration des Audit-Ledgers (Hash-Kette mit Anchor).
 *
 * @param enabled       Deny-by-Default: erst mit {@code true} werden Audit-Ereignisse
 *                      aufgezeichnet und Retention/Bereinigung ausgefuehrt.
 * @param retentionDays Aufbewahrung in Tagen; {@code 0} bedeutet unbegrenzt. Aeltere
 *                      Ereignisse werden als Praefix kettenkonform entfernt (Anchor bleibt).
 */
@ConfigurationProperties(prefix = "jclaw.security.audit")
public record AuditProperties(boolean enabled, int retentionDays) {

    public AuditProperties {
        if (retentionDays < 0) {
            retentionDays = 0;
        }
    }
}
