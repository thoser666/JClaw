package biz.brumm.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class PromptCacheEntryTest {

    @Test
    void defaultsAndValues() {
        Instant now = Instant.now();
        PromptCacheEntry entry = new PromptCacheEntry("s1", "Hallo Welt", 42, now);
        assertThat(entry.sessionId()).isEqualTo("s1");
        assertThat(entry.prompt()).isEqualTo("Hallo Welt");
        assertThat(entry.tokenCount()).isEqualTo(42);
        assertThat(entry.warmedAt()).isEqualTo(now);
    }
}