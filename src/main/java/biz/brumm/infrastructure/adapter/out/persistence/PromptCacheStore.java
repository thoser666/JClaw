package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.PromptCacheEntry;
import biz.brumm.domain.port.out.PromptCachePort;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * In-Memory-Implementierung des {@link PromptCachePort} (P4-17).
 * <p>
 * Hält Prompt-Cache-Einträge mit LRU-Zugriffsreihenfolge. Keine externe
 * Abhängigkeit, reine JVM-Speicherung.
 */
@Component
public class PromptCacheStore implements PromptCachePort {

    private final Map<String, PromptCacheEntry> store = new LinkedHashMap<>(16, 0.75f, true);

    @Override
    public PromptCacheEntry get(String sessionId) {
        return store.get(sessionId);
    }

    @Override
    public void put(String sessionId, PromptCacheEntry entry) {
        if (sessionId == null || entry == null) {
            return;
        }
        store.put(sessionId, entry);
    }

    @Override
    public void remove(String sessionId) {
        store.remove(sessionId);
    }

    @Override
    public List<String> sessionIds() {
        return new ArrayList<>(store.keySet());
    }

    @Override
    public int size() {
        return store.size();
    }

    @Override
    public void clear() {
        store.clear();
    }

    /**
     * @return alle Cache-Einträge (für Diagnose/Tests)
     */
    public Map<String, PromptCacheEntry> allEntries() {
        return Map.copyOf(store);
    }

    /**
     * Entfernt Einträge, die älter als das gegebene Cutoff sind.
     * Gibt die Anzahl der entfernten Einträge zurück.
     */
    public int evictOlderThan(Instant cutoff) {
        List<String> toRemove = new ArrayList<>();
        for (Map.Entry<String, PromptCacheEntry> e : store.entrySet()) {
            if (e.getValue().warmedAt().isBefore(cutoff)) {
                toRemove.add(e.getKey());
            }
        }
        toRemove.forEach(store::remove);
        return toRemove.size();
    }
}