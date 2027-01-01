-- P4-44: Lease-Ablauf fuer abgeholte Browser- und Computer-Use-Befehle.
-- Abgelaufene SENT-Befehle werden erneut in die Warteschlange gestellt.
ALTER TABLE browser_command ADD COLUMN IF NOT EXISTS lease_expires_at TIMESTAMP;
ALTER TABLE computer_use_command ADD COLUMN IF NOT EXISTS lease_expires_at TIMESTAMP;
