package biz.brumm.domain.service;

import biz.brumm.config.PromptCacheProperties;
import biz.brumm.domain.model.PromptCacheEntry;
import biz.brumm.domain.port.out.PromptCachePort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PromptCacheServiceTest {

    private PromptCachePort port() {
        return new PromptCachePort() {
            private final java.util.Map<String, PromptCacheEntry> m = new java.util.LinkedHashMap<>();

            @Override
            public PromptCacheEntry get(String sessionId) {
                return m.get(sessionId);
            }

            @Override
            public void put(String sessionId, PromptCacheEntry entry) {
                m.put(sessionId, entry);
            }

            @Override
            public void remove(String sessionId) {
                m.remove(sessionId);
            }

            @Override
            public List<String> sessionIds() {
                return List.copyOf(m.keySet());
            }

            @Override
            public int size() {
                return m.size();
            }

            @Override
            public void clear() {
                m.clear();
            }
        };
    }

    @Test
    void putAndGet() {
        PromptCacheService service = new PromptCacheService(
                new PromptCacheProperties(true, 100, 0.85, true, 300), port(),
                mockCompaction(null));
        service.put("s1", "Hallo Welt");
        PromptCacheEntry entry = service.get("s1");
        assertThat(entry).isNotNull();
        assertThat(entry.prompt()).isEqualTo("Hallo Welt");
        assertThat(entry.tokenCount()).isGreaterThan(0);
        assertThat(service.size()).isEqualTo(1);
    }

    @Test
    void disabledReturnsNullAndNoOp() {
        PromptCacheService service = new PromptCacheService(
                new PromptCacheProperties(false, 100, 0.85, true, 300), port(),
                mockCompaction(null));
        service.put("s1", "Hallo");
        assertThat(service.get("s1")).isNull();
        assertThat(service.size()).isEqualTo(0);
    }

    @Test
    void sessionIdsAndClear() {
        PromptCacheService service = new PromptCacheService(
                new PromptCacheProperties(true, 100, 0.85, true, 300), port(),
                mockCompaction(null));
        service.put("s1", "a");
        service.put("s2", "b");
        assertThat(service.sessionIds()).containsExactlyInAnyOrder("s1", "s2");
        service.clear();
        assertThat(service.size()).isEqualTo(0);
    }

    @Test
    void maybeAutoCompactBelowRatioDoesNothing() {
        PromptCacheService service = new PromptCacheService(
                new PromptCacheProperties(true, 100, 0.85, true, 300), port(),
                mockCompaction(null));
        boolean compacted = service.maybeAutoCompact("s1", 80, 100);
        assertThat(compacted).isFalse();
    }

    @Test
    void maybeAutoCompactAtRatioTriggers() {
        biz.brumm.domain.service.CompactionService compaction = mock(
                biz.brumm.domain.service.CompactionService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<biz.brumm.domain.service.CompactionService> compactionProvider = mock(ObjectProvider.class);
        when(compactionProvider.getIfAvailable()).thenReturn(compaction);
        PromptCacheService service = new PromptCacheService(
                new PromptCacheProperties(true, 100, 0.85, true, 300), port(),
                compactionProvider);
        boolean compacted = service.maybeAutoCompact("s1", 85, 100);
        assertThat(compacted).isTrue();
    }

    @Test
    void prewarmIdleWithoutCompactionReturnsZero() {
        PromptCacheService service = new PromptCacheService(
                new PromptCacheProperties(true, 100, 0.85, true, 300), port(),
                mockCompaction(null));
        service.put("s1", "Hallo");
        int warmed = service.prewarmIdleSessions();
        assertThat(warmed).isEqualTo(0);
    }

    private ObjectProvider<biz.brumm.domain.service.CompactionService> mockCompaction(
            biz.brumm.domain.service.CompactionService c) {
        @SuppressWarnings("unchecked")
        ObjectProvider<biz.brumm.domain.service.CompactionService> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(c);
        return p;
    }
}