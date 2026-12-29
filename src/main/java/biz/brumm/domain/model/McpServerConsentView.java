package biz.brumm.domain.model;

import java.time.Instant;

/** Uebersichtseintrag eines MCP-Servers inklusive Freigabestatus. */
public record McpServerConsentView(String serverId, String serverName, McpConsentStatus status,
                                   Instant decidedAt, String decidedBy) {
}
