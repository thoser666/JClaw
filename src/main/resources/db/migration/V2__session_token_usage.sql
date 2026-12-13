-- V2: Token-Verbrauch pro Session aufsummieren.
-- Der Verbrauch eines Turns steht bisher nur in der Antwort und im Log; nach einem Neustart
-- ist er weg. Zwei Zaehler reichen: Prompt- und Completion-Tokens werden beim Abschluss
-- eines Turns addiert. Bestehende Zeilen starten bei 0.

ALTER TABLE session ADD COLUMN IF NOT EXISTS prompt_tokens BIGINT NOT NULL DEFAULT 0;
ALTER TABLE session ADD COLUMN IF NOT EXISTS completion_tokens BIGINT NOT NULL DEFAULT 0;
