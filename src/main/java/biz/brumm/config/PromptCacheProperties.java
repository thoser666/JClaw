package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Konfiguration für Prompt Caching (P4-17).
 *
 * @param enabled          Prompt-Caching aktivieren (Deny-by-Default)
 * @param maxEntries       Maximale Anzahl gecachter Prompts (LRU-Verhalten bei Überschreitung)
 * @param autoCompactRatio Automatische Compaction auslösen, wenn das Kontext-Fenster
 *                         diesen Anteil (0.0-1.0, Standard 0.85 = 85%) erreicht
 * @param prewarmIdle      Vorsorgliches Vorwärmen von Idle-Caches aktivieren
 * @param prewarmInterval  Intervall für das Vorwärmen in Sekunden
 */
@ConfigurationProperties(prefix = "jclaw.promptcache")
public record PromptCacheProperties(
        boolean enabled,
        int maxEntries,
        double autoCompactRatio,
        boolean prewarmIdle,
        int prewarmInterval
) {
    public PromptCacheProperties {
        if (maxEntries <= 0) maxEntries = 100;
        if (autoCompactRatio <= 0 || autoCompactRatio > 1) autoCompactRatio = 0.85;
        if (prewarmInterval <= 0) prewarmInterval = 300;
    }
}