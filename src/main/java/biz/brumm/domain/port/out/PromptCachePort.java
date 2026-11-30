package biz.brumm.domain.port.out;

import biz.brumm.domain.model.PromptCacheEntry;

/**
 * Port für den Prompt-Cache (P4-17 Prompt Caching).
 * <p>
 * Ermöglicht das Wiederverwenden von warmen Prompts über Session-Grenzen
 * hinweg (z. B. bei Compaction-Runs oder parallelen Agent-Läufen) und
 * vorsorgliches Vorwärmen (prewarm) von Idle-Caches.
 */
public interface PromptCachePort {

    /**
     * Liefert den gecachten Prompt für die Session oder {@code null}, wenn
     * kein Eintrag vorhanden ist.
     */
    PromptCacheEntry get(String sessionId);

    /**
     * Schreibt einen Prompt in den Cache (überschreibt vorhandenen Eintrag).
     */
    void put(String sessionId, PromptCacheEntry entry);

    /**
     * Entfernt den Eintrag für die Session.
     */
    void remove(String sessionId);

    /**
     * Gibt alle gecachten Sessions zurück.
     */
    java.util.List<String> sessionIds();

    /**
     * @return Anzahl der gecachten Einträge
     */
    int size();

    /**
     * Leert den gesamten Cache.
     */
    void clear();
}