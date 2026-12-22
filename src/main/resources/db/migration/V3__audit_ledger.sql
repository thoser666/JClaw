-- V3: Persistentes, manipulationserkennbares Audit-Ledger mit Hash-Kette und Anchor.
-- sequence ist die lueckenlose Ordnungsnummer; prev_hash/entry_hash bilden die SHA-256-Kette.
CREATE TABLE IF NOT EXISTS audit_event (
    sequence BIGINT PRIMARY KEY,
    occurred_at TIMESTAMP NOT NULL,
    actor VARCHAR(255),
    session_id VARCHAR(255),
    event_type VARCHAR(100) NOT NULL,
    target VARCHAR(500),
    outcome VARCHAR(32),
    metadata_json CLOB NOT NULL,
    prev_hash VARCHAR(64) NOT NULL,
    entry_hash VARCHAR(64) NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_audit_event_occurred ON audit_event(occurred_at);
CREATE INDEX IF NOT EXISTS idx_audit_event_type ON audit_event(event_type);
CREATE INDEX IF NOT EXISTS idx_audit_event_outcome ON audit_event(outcome);
CREATE INDEX IF NOT EXISTS idx_audit_event_actor ON audit_event(actor);

-- Genau eine Anchor-Zeile (id=1): Kettenende schuetzt gegen Abschneiden am Ende,
-- pruned_through_* ist die Retention-Grenze fuer den ersten verbliebenen Eintrag.
CREATE TABLE IF NOT EXISTS audit_anchor (
    id INT PRIMARY KEY,
    last_sequence BIGINT NOT NULL,
    last_hash VARCHAR(64) NOT NULL,
    pruned_through_sequence BIGINT NOT NULL,
    pruned_through_hash VARCHAR(64) NOT NULL
);

INSERT INTO audit_anchor (id, last_sequence, last_hash, pruned_through_sequence, pruned_through_hash)
SELECT 1, 0, '0000000000000000000000000000000000000000000000000000000000000000',
       0, '0000000000000000000000000000000000000000000000000000000000000000'
WHERE NOT EXISTS (SELECT 1 FROM audit_anchor WHERE id = 1);
