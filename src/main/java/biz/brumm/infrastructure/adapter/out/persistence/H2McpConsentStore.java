package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.McpConsentStatus;
import biz.brumm.domain.model.McpServerConsent;
import biz.brumm.domain.model.McpToolConsent;
import biz.brumm.domain.port.out.McpConsentStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * H2-Persistenz der MCP-Freigaben (Tabellen {@code mcp_server_consent} und
 * {@code mcp_tool_consent}, Migration V7, Issue #66). STATUS, Zeitstempel und Akteur
 * ueberleben Neustarts; es gibt keine automatische Freigabe.
 */
@Repository
public class H2McpConsentStore implements McpConsentStore {

    private static final String SERVER_COLUMNS = "server_id, status, decided_at, decided_by";
    private static final String TOOL_COLUMNS = "tool_name, server_id, status, decided_at, decided_by";
    private static final String SELECT_SERVERS = "SELECT " + SERVER_COLUMNS + " FROM mcp_server_consent";
    private static final String SELECT_TOOLS = "SELECT " + TOOL_COLUMNS + " FROM mcp_tool_consent";

    private final JdbcTemplate jdbc;

    public H2McpConsentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public McpServerConsent saveServer(McpServerConsent consent) {
        jdbc.update("MERGE INTO mcp_server_consent (" + SERVER_COLUMNS + ") KEY(server_id) VALUES (?, ?, ?, ?)",
                consent.serverId(), consent.status().name(), toTimestamp(consent.decidedAt()), consent.decidedBy());
        return consent;
    }

    @Override
    public Optional<McpServerConsent> findServer(String serverId) {
        return jdbc.query(SELECT_SERVERS + " WHERE server_id = ?", serverMapper(), serverId)
                .stream().findFirst();
    }

    @Override
    public List<McpServerConsent> findAllServers() {
        return jdbc.query(SELECT_SERVERS + " ORDER BY server_id", serverMapper());
    }

    @Override
    public McpToolConsent saveTool(McpToolConsent consent) {
        jdbc.update("MERGE INTO mcp_tool_consent (" + TOOL_COLUMNS + ") KEY(tool_name) VALUES (?, ?, ?, ?, ?)",
                consent.toolName(), consent.serverId(), consent.status().name(),
                toTimestamp(consent.decidedAt()), consent.decidedBy());
        return consent;
    }

    @Override
    public Optional<McpToolConsent> findTool(String toolName) {
        return jdbc.query(SELECT_TOOLS + " WHERE tool_name = ?", toolMapper(), toolName)
                .stream().findFirst();
    }

    @Override
    public List<McpToolConsent> findAllTools() {
        return jdbc.query(SELECT_TOOLS + " ORDER BY tool_name", toolMapper());
    }

    private static RowMapper<McpServerConsent> serverMapper() {
        return (rs, rowNum) -> new McpServerConsent(
                rs.getString("server_id"),
                McpConsentStatus.valueOf(rs.getString("status")),
                toInstant(rs.getTimestamp("decided_at")),
                rs.getString("decided_by"));
    }

    private static RowMapper<McpToolConsent> toolMapper() {
        return (rs, rowNum) -> new McpToolConsent(
                rs.getString("tool_name"),
                rs.getString("server_id"),
                McpConsentStatus.valueOf(rs.getString("status")),
                toInstant(rs.getTimestamp("decided_at")),
                rs.getString("decided_by"));
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
