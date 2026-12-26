-- P4-27/P4-30: Run-History mit Speicherbudget und dauerhafte Automation-Claims.
CREATE TABLE IF NOT EXISTS agent_run (
    run_id VARCHAR(255) PRIMARY KEY,
    kind VARCHAR(32) NOT NULL,
    session_id VARCHAR(255),
    status VARCHAR(32) NOT NULL,
    started_at TIMESTAMP NOT NULL,
    finished_at TIMESTAMP,
    size_bytes BIGINT NOT NULL DEFAULT 0,
    trajectory_json CLOB NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_agent_run_started ON agent_run(started_at);
CREATE INDEX IF NOT EXISTS idx_agent_run_status ON agent_run(status);

CREATE TABLE IF NOT EXISTS automation_run (
    run_key VARCHAR(500) PRIMARY KEY,
    kind VARCHAR(32) NOT NULL,
    ref_id VARCHAR(255) NOT NULL,
    status VARCHAR(32) NOT NULL,
    started_at TIMESTAMP NOT NULL,
    finished_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_automation_run_started ON automation_run(started_at);
