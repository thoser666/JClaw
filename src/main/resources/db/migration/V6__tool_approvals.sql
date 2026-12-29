-- Issue #61: persistente Operator-Freigaben fuer schreibende Tool-Aufrufe in tainted Laeufen.
CREATE TABLE IF NOT EXISTS tool_approval (
    id VARCHAR(255) PRIMARY KEY,
    run_id VARCHAR(255) NOT NULL,
    tool_name VARCHAR(255) NOT NULL,
    argument_hash VARCHAR(64) NOT NULL,
    argument_summary VARCHAR(500),
    taint_sources CLOB,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    decided_at TIMESTAMP,
    decided_by VARCHAR(255),
    used_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_tool_approval_status ON tool_approval(status);
CREATE INDEX IF NOT EXISTS idx_tool_approval_run ON tool_approval(run_id);
