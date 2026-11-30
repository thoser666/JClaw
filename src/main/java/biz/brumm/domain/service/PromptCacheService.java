package biz.brumm.domain.service;

import biz.brumm.config.PromptCacheProperties;
import biz.brumm.domain.model.PromptCacheEntry;
import biz.brumm.domain.port.out.PromptCachePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * Prompt-Cache-Service (P4-17 Prompt Caching).
 * <p>
 * Verwaltet einen warmen In-Memory-Cache von komprimierten Prompts pro Session.
 * Follows OpenClaw 2026.11.11: Compaction reuses the warm prompt cache across
 * routes, read-only prewarms keep idle caches warm, automatic compaction starts
 * at 85% of the context window.
 * <p>
 * Feature-Gating: {@code jclaw.promptcache.enabled} (Deny-by-Default). Ohne
 * aktivierten Cache bleiben die Methoden No-ops bzw. liefern leere Ergebnisse.
 */
@Service
public class PromptCacheService {

    private static final Logger log = LoggerFactory.getLogger(PromptCacheService.class);

    private final PromptCacheProperties properties;
    private final ObjectProvider<biz.brumm.domain.service.CompactionService> compactionProvider;
    private final PromptCachePort cachePort;

    public PromptCacheService(PromptCacheProperties properties,
                              PromptCachePort cachePort,
                              ObjectProvider<biz.brumm.domain.service.CompactionService> compactionProvider) {
        this.properties = properties;
        this.cachePort = cachePort;
        this.compactionProvider = compactionProvider;
    }

    /* ---------- Cache-Operationen ---------- */

    /**
     * Liefert den gecachten Prompt für die Session oder {@code null}.
     */
    public PromptCacheEntry get(String sessionId) {
        if (!properties.enabled() || sessionId == null || sessionId.isBlank()) {
            return null;
        }
        return cachePort.get(sessionId);
    }

    /**
     * Speichert einen Prompt im Cache.
     */
    public void put(String sessionId, String prompt) {
        if (!properties.enabled() || sessionId == null || sessionId.isBlank() || prompt == null) {
            return;
        }
        int tokenCount = estimateTokenCount(prompt);
        PromptCacheEntry entry = new PromptCacheEntry(sessionId, prompt, tokenCount, Instant.now());
        cachePort.put(sessionId, entry);
        log.debug("Prompt-Cache: Session '{}' gespeichert ({} Token, {} Einträge).",
                sessionId, tokenCount, cachePort.size());
    }

    /**
     * Entfernt den Cache-Eintrag für die Session.
     */
    public void remove(String sessionId) {
        if (sessionId == null) {
            return;
        }
        cachePort.remove(sessionId);
    }

    /**
     * @return Anzahl der gecachten Einträge
     */
    public int size() {
        return cachePort.size();
    }

    /**
     * Liefert die IDs aller gecachten Sessions.
     */
    public java.util.List<String> sessionIds() {
        return cachePort.sessionIds();
    }

    /**
     * Leert den gesamten Cache.
     */
    public void clear() {
        cachePort.clear();
    }

    /* ---------- Prewarm (idle Caches) ---------- */

    /**
     * Vorsorgliches Vorwärmen aller Sessions, die seit {@code prewarmInterval}
     * Sekunden nicht mehr genutzt wurden.
     *
     * @return Anzahl der vorgewärmten Sessions
     */
    public int prewarmIdleSessions() {
        if (!properties.enabled() || !properties.prewarmIdle()) {
            return 0;
        }
        biz.brumm.domain.service.CompactionService compaction = compactionProvider.getIfAvailable();
        if (compaction == null) {
            return 0;
        }
        Instant cutoff = Instant.now().minusSeconds(properties.prewarmInterval());
        int warmed = 0;
        for (String sessionId : cachePort.sessionIds()) {
            PromptCacheEntry entry = cachePort.get(sessionId);
            if (entry == null || entry.warmedAt().isBefore(cutoff)) {
                try {
                    compactionNeededAndCompact(sessionId);
                    warmed++;
                } catch (Exception e) {
                    log.warn("Prewarm für Session '{}' fehlgeschlagen: {}", sessionId, e.getMessage());
                }
            }
        }
        log.info("Prewarm: {} Session(s) vorgewärmt ({} Einträge insgesamt).", warmed, cachePort.size());
        return warmed;
    }

    /* ---------- Auto-Compaction bei 85% Context-Fenster ---------- */

    /**
     * Prüft, ob für die Session eine automatische Compaction nötig ist
     * (basierend auf dem geschätzten Token-Anteil des Kontext-Fensters).
     *
     * @param sessionId  Ziel-Session
     * @param currentTokens Aktuelle Token-Anzahl im Kontext-Fenster
     * @param maxTokens  Maximale Token-Kapazität des Kontext-Fensters
     * @return {@code true}, wenn Compaction ausgelöst wurde
     */
    public boolean maybeAutoCompact(String sessionId, int currentTokens, int maxTokens) {
        if (!properties.enabled() || maxTokens <= 0) {
            return false;
        }
        double ratio = (double) currentTokens / maxTokens;
        if (ratio >= properties.autoCompactRatio()) {
            log.info("Auto-Compaction für Session '{}': {:.1f}% des Kontext-Fensters genutzt.",
                    sessionId, ratio * 100);
            compactionNeededAndCompact(sessionId);
            return true;
        }
        return false;
    }

    private void compactionNeededAndCompact(String sessionId) {
        biz.brumm.domain.service.CompactionService compaction = compactionProvider.getIfAvailable();
        if (compaction == null) {
            return;
        }
        compaction.compact(java.util.List.of());
    }

    /* ---------- Hilfen ---------- */

    private static int estimateTokenCount(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        return Math.max(1, text.length() / 4);
    }

    /**
     * @return UUID für eine neue Session (Tests/Hilfe)
     */
    public static String newSessionId() {
        return java.util.UUID.randomUUID().toString();
    }
}