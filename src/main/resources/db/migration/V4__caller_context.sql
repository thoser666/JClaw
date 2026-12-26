-- P4-31: Rechte-Vererbung fuer Hintergrundarbeit, Cron-Jobs und abgetrennte Laeufe.
-- Gespeicherte Aufrufer-Kontexte (JSON) reisen mit dem Task/Job/Follow-up mit.
ALTER TABLE api_key ADD COLUMN IF NOT EXISTS role VARCHAR(100) DEFAULT 'system';
UPDATE api_key SET role = 'system' WHERE role IS NULL;
ALTER TABLE cron_job ADD COLUMN IF NOT EXISTS caller_context VARCHAR(4000);
ALTER TABLE background_task ADD COLUMN IF NOT EXISTS caller_context VARCHAR(4000);
ALTER TABLE follow_up ADD COLUMN IF NOT EXISTS caller_context VARCHAR(4000);
