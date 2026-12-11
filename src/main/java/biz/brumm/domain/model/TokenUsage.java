package biz.brumm.domain.model;

/**
 * Gemessener Token-Verbrauch eines Agentenlaufs (eines Turns).
 * <p>
 * Die Zahlen kommen aus der Provider-Antwort ({@code prompt_eval_count} bzw.
 * {@code eval_count} bei Ollama) und werden über alle Modellaufrufe eines Turns
 * summiert — inklusive der zusätzlichen Aufrufe für Tool-Runden.
 *
 * @param promptTokens     Tokens der gesendeten Prompts (Summe über alle Aufrufe)
 * @param completionTokens Tokens der Modellantworten (Summe über alle Aufrufe)
 */
public record TokenUsage(int promptTokens, int completionTokens) {

    public static final TokenUsage NONE = new TokenUsage(0, 0);

    public TokenUsage {
        if (promptTokens < 0 || completionTokens < 0) {
            throw new IllegalArgumentException(
                    "Token-Zahlen dürfen nicht negativ sein: prompt=" + promptTokens + ", completion=" + completionTokens);
        }
    }

    public int totalTokens() {
        return promptTokens + completionTokens;
    }

    public boolean isEmpty() {
        return promptTokens == 0 && completionTokens == 0;
    }

    public TokenUsage plus(TokenUsage other) {
        if (other == null) {
            return this;
        }
        return new TokenUsage(promptTokens + other.promptTokens(), completionTokens + other.completionTokens());
    }
}
