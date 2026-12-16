package biz.brumm.domain.model;

import java.time.Instant;

/**
 * Eine Session mit ihrem aufsummierten Token-Verbrauch.
 * <p>
 * {@code promptTokens} und {@code completionTokens} sind Summen über alle Turns. Sie starten
 * bei 0 und wachsen mit jedem abgeschlossenen Lauf; die Summe beider ist der Gesamtverbrauch.
 */
public record Session(String sessionId, String displayName, String group,
                      Instant sessionStartedAt, Instant lastInteractionAt, Instant updatedAt,
                      long promptTokens, long completionTokens) {

    public Session(String sessionId, String displayName, String group,
                   Instant sessionStartedAt, Instant lastInteractionAt, Instant updatedAt) {
        this(sessionId, displayName, group, sessionStartedAt, lastInteractionAt, updatedAt, 0, 0);
    }

    public Session(String sessionId, String displayName, Instant sessionStartedAt,
                   Instant lastInteractionAt, Instant updatedAt) {
        this(sessionId, displayName, null, sessionStartedAt, lastInteractionAt, updatedAt, 0, 0);
    }

    /** Gesamtverbrauch über alle Turns: Prompt- plus Completion-Tokens. */
    public long totalTokens() {
        return promptTokens + completionTokens;
    }
}
