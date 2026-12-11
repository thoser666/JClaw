package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Konfiguration für Kontext-Compaction (P1-10).
 * <p>
 * Die Token-Schwelle ist die eigentliche Grenze: Sie greift, sobald der Provider für die
 * Konversation eine gemessene Prompt-Größe über der Schwelle meldet. Die Nachrichtenzahl
 * ist nur die Rückfallregel, solange noch keine Messung vorliegt (z. B. erster Turn nach
 * einem Neustart).
 *
 * @param enabled         Compaction aktivieren (Deny-by-Default)
 * @param threshold       Rückfall-Schwelle: Mindestanzahl Nachrichten ohne Token-Messung
 * @param retainCount     Anzahl der jüngsten Nachrichten, die nie komprimiert werden
 * @param summaryPrompt   System-Prompt für die Zusammenfassung
 * @param tokenThreshold  Prompt-Tokens, ab denen komprimiert wird (gemessen vom Provider)
 */
@ConfigurationProperties(prefix = "jclaw.compaction")
public record CompactionProperties(boolean enabled, int threshold, int retainCount, String summaryPrompt,
                                   int tokenThreshold) {

    public static final int DEFAULT_THRESHOLD = 20;
    public static final int DEFAULT_RETAIN_COUNT = 4;
    /** Passt zum Standard-Kontextfenster {@code num-ctx=8192} und lässt Platz für die Antwort. */
    public static final int DEFAULT_TOKEN_THRESHOLD = 6000;

    public CompactionProperties(boolean enabled, int threshold, int retainCount, String summaryPrompt) {
        this(enabled, threshold, retainCount, summaryPrompt, 0);
    }

    public CompactionProperties {
        if (threshold <= 0) {
            threshold = DEFAULT_THRESHOLD;
        }
        if (retainCount <= 0) {
            retainCount = DEFAULT_RETAIN_COUNT;
        }
        if (tokenThreshold <= 0) {
            tokenThreshold = DEFAULT_TOKEN_THRESHOLD;
        }
        if (summaryPrompt == null || summaryPrompt.isBlank()) {
            summaryPrompt = """
                    Du bist ein präziser Assistent. Fasse den folgenden Konversationsverlauf in 3-5 Sätzen zusammen.
                    Behalte die wichtigsten Fakten, Benutzeranforderungen und getroffenen Entscheidungen bei.
                    Antworte auf Deutsch.
                    """;
        }
    }
}
