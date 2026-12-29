package biz.brumm.domain.model;

import java.time.Instant;

/** Uebersichtseintrag eines MCP-Tools inklusive Freigabestatus und Metadaten. */
public record McpToolConsentView(String serverId, String toolName, String rawToolName, String description,
                                 boolean readOnlyHint, McpConsentStatus status, Instant decidedAt,
                                 String decidedBy) {
}
