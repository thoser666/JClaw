package biz.brumm.domain.model;

/** Entdecktes MCP-Tool mit prefixed Modellnamen und Metadaten fuer die Uebersicht. */
public record McpToolInfo(String serverId, String serverName, String toolName, String rawToolName,
                          String description, boolean readOnlyHint) {
}
