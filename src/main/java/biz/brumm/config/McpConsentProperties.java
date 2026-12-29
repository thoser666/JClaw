package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Konfiguration der expliziten Betreiber-Freigabe fuer MCP-Server und -Tools (Issue #66).
 * Standard ist {@code required=true} (Deny-by-Default: neue Server und Tools starten als
 * {@code PENDING}). {@code auto-approve-servers} nimmt bewusst vorfreigegebene Server auf.
 *
 * @param required            Erzwingt die Freigabe; {@code false} stellt das alte Verhalten her.
 * @param autoApproveServers  Server-IDs, deren neue Server/Tools automatisch freigegeben werden.
 */
@ConfigurationProperties(prefix = "jclaw.mcp.consent")
public record McpConsentProperties(Boolean required, List<String> autoApproveServers) {

    public static final boolean DEFAULT_REQUIRED = true;

    public McpConsentProperties {
        required = required == null ? DEFAULT_REQUIRED : required;
        autoApproveServers = autoApproveServers == null ? List.of() : autoApproveServers.stream()
                .filter(serverId -> serverId != null && !serverId.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
    }

    public static McpConsentProperties defaults() {
        return new McpConsentProperties(true, List.of());
    }

    public boolean isRequired() {
        return Boolean.TRUE.equals(required);
    }

    public boolean autoApproves(String serverId) {
        return serverId != null && autoApproveServers.contains(serverId);
    }
}
