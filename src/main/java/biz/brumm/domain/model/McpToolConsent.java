package biz.brumm.domain.model;

import java.time.Instant;

/** Persistierte Freigabe-Entscheidung fuer ein MCP-Tool. */
public record McpToolConsent(String toolName, String serverId, McpConsentStatus status, Instant decidedAt,
                             String decidedBy) {
}
