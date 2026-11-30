package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.PromptCacheEntry;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PromptCacheStoreTest {

    @Test
    void putAndGetRoundTrip() {
        PromptCacheStore store = new PromptCacheStore();
        PromptCacheEntry entry = new PromptCacheEntry("s1", "Hallo", 10, Instant.now());
        store.put("s1", entry);
        assertThat(store.get("s1")).isEqualTo(entry);
        assertThat(store.size()).isEqualTo(1);
        assertThat(store.sessionIds()).containsExactly("s1");
    }

    @Test
    void putOverwritesExisting() {
        PromptCacheStore store = new PromptCacheStore();
        store.put("s1", new PromptCacheEntry("s1", "alt", 1, Instant.now()));
        store.put("s1", new PromptCacheEntry("s1", "neu", 2, Instant.now()));
        assertThat(store.get("s1").prompt()).isEqualTo("neu");
        assertThat(store.size()).isEqualTo(1);
    }

    @Test
    void removeDeletesEntry() {
        PromptCacheStore store = new PromptCacheStore();
        store.put("s1", new PromptCacheEntry("s1", "x", 1, Instant.now()));
        store.remove("s1");
        assertThat(store.get("s1")).isNull();
        assertThat(store.size()).isEqualTo(0);
    }

    @Test
    void clearRemovesAll() {
        PromptCacheStore store = new PromptCacheStore();
        store.put("s1", new PromptCacheEntry("s1", "a", 1, Instant.now()));
        store.put("s2", new PromptCacheEntry("s2", "b", 1, Instant.now()));
        store.clear();
        assertThat(store.size()).isEqualTo(0);
        assertThat(store.sessionIds()).isEmpty();
    }

    @Test
    void evictOlderThanRemovesStaleEntries() {
        PromptCacheStore store = new PromptCacheStore();
        Instant old = Instant.now().minusSeconds(100);
        Instant recent = Instant.now();
        store.put("old", new PromptCacheEntry("old", "a", 1, old));
        store.put("recent", new PromptCacheEntry("recent", "b", 1, recent));
        int removed = store.evictOlderThan(Instant.now().minusSeconds(50));
        assertThat(removed).isEqualTo(1);
        assertThat(store.get("old")).isNull();
        assertThat(store.get("recent")).isNotNull();
    }

    @Test
    void sessionIdsReturnsAll() {
        PromptCacheStore store = new PromptCacheStore();
        store.put("a", new PromptCacheEntry("a", "x", 1, Instant.now()));
        store.put("b", new PromptCacheEntry("b", "y", 1, Instant.now()));
        store.put("c", new PromptCacheEntry("c", "z", 1, Instant.now()));
        assertThat(store.sessionIds()).containsExactlyInAnyOrder("a", "b", "c");
    }
}