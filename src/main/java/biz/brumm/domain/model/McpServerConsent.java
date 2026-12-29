package biz.brumm.domain.model;

import java.time.Instant;

/** Persistierte Freigabe-Entscheidung fuer einen MCP-Server. */
public record McpServerConsent(String serverId, McpConsentStatus status, Instant decidedAt, String decidedBy) {
}
