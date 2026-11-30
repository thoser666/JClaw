package biz.brumm.domain.model;

import java.time.Instant;

/**
 * Eintrag im Prompt-Cache (P4-17 Prompt Caching).
 * <p>
 * Speichert den warmen Prompt (komprimierten Konversationskontext) einer
 * Session inklusive Token-Anzahl und Zeitstempel, sodass Folgeanfragen den
 * Cache wiederverwenden können statt den Prompt neu aufzubauen.
 *
 * @param sessionId  Zugehörige Session
 * @param prompt     Gecachter Prompt-Text (bereits komprimiert)
 * @param tokenCount Geschätzte Token-Anzahl des gecachten Prompts
 * @param warmedAt   Zeitpunkt, zu dem der Prompt zuletzt in den Cache geschrieben wurde
 */
public record PromptCacheEntry(String sessionId, String prompt, int tokenCount, Instant warmedAt) {
}