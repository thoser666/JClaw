-- V2: Token-Verbrauch pro Session aufsummieren. Bestehende Zeilen starten bei 0.
ALTER TABLE session ADD COLUMN prompt_tokens BIGINT NOT NULL DEFAULT 0;
ALTER TABLE session ADD COLUMN completion_tokens BIGINT NOT NULL DEFAULT 0;
