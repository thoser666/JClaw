package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Map;

/**
 * Konfiguration der Aufrufer-Rollen (P4-31).
 *
 * <p>{@code default-role} gilt fuer Anfragen ohne zugeordnete Rolle (z. B. lokale Aufrufe ohne
 * API-Token). Standard ist {@code system}: uneingeschraenkt wie bisher. Rollen unter
 * {@code roles.<name>} begrenzen Werkzeuge ({@code tools}), Sandbox-Regeln ({@code shell},
 * {@code file-write}) und Kommunikationsgrenzen ({@code channels}). Eine unbekannte Rolle
 * wirkt fail-closed (keine Rechte).</p>
 */
@ConfigurationProperties(prefix = "jclaw.security.caller")
public record CallerProperties(String defaultRole, Map<String, Role> roles) {

    public static final String SYSTEM_ROLE = "system";

    public CallerProperties {
        defaultRole = (defaultRole == null || defaultRole.isBlank()) ? SYSTEM_ROLE : defaultRole.trim();
        roles = roles == null ? Map.of() : Map.copyOf(roles);
    }

    /**
     * Rechte einer Rolle. {@code null} bei einer Liste bedeutet "nicht eingeschraenkt";
     * eine leere Liste bedeutet "nichts erlaubt".
     */
    public record Role(List<String> tools, Boolean shell, Boolean fileWrite, List<String> channels) {

        public Role {
            tools = tools == null ? null : List.copyOf(tools);
            channels = channels == null ? null : List.copyOf(channels);
        }
    }
}
