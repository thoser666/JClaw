-- Issue #66: persistente Betreiber-Freigabe fuer MCP-Server und -Tools (Deny-by-Default: PENDING).
CREATE TABLE IF NOT EXISTS mcp_server_consent (
    server_id VARCHAR(255) PRIMARY KEY,
    status VARCHAR(32) NOT NULL,
    decided_at TIMESTAMP,
    decided_by VARCHAR(255)
);

CREATE TABLE IF NOT EXISTS mcp_tool_consent (
    tool_name VARCHAR(255) PRIMARY KEY,
    server_id VARCHAR(255) NOT NULL,
    status VARCHAR(32) NOT NULL,
    decided_at TIMESTAMP,
    decided_by VARCHAR(255)
);

CREATE INDEX IF NOT EXISTS idx_mcp_tool_consent_server ON mcp_tool_consent(server_id);
