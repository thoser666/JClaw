package biz.brumm.domain.model;

import java.time.Instant;

/**
 * Eine Session mit ihrem aufsummierten Token-Verbrauch.
 * <p>
 * {@code promptTokens} und {@code completionTokens} sind Summen ueber alle Turns. Sie starten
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

    public Session(String sessionId, String displayName, Instant sessionStartedAt,
                   Instant lastInteractionAt, Instant updatedAt, long promptTokens, long completionTokens) {
        this(sessionId, displayName, null, sessionStartedAt, lastInteractionAt, updatedAt,
                promptTokens, completionTokens);
    }

    /** Verbrauch als {@link TokenUsage}; die Zaehler sind auf {@code int} begrenzt. */
    public TokenUsage usage() {
        return new TokenUsage(clamp(promptTokens), clamp(completionTokens));
    }

    /** Neue Session mit um {@code addition} erhoehtem Verbrauch. */
    public Session plusUsage(TokenUsage addition) {
        if (addition == null || addition.isEmpty()) {
            return this;
        }
        return new Session(sessionId, displayName, group, sessionStartedAt, lastInteractionAt, updatedAt,
                promptTokens + addition.promptTokens(), completionTokens + addition.completionTokens());
    }

    private static int clamp(long value) {
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, value));
    }
}
