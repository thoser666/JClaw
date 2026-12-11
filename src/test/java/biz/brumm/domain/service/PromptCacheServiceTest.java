package biz.brumm.domain.service;

import biz.brumm.config.PromptCacheProperties;
import biz.brumm.domain.model.CompactionResult;
import biz.brumm.domain.model.ConversationMessage;
import biz.brumm.domain.model.PromptCacheEntry;
import biz.brumm.domain.port.out.ConversationStore;
import biz.brumm.domain.port.out.PromptCachePort;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PromptCacheServiceTest {

    private static final PromptCacheProperties ENABLED =
            new PromptCacheProperties(true, 100, 0.85, true, 300);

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

    private ObjectProvider<CompactionService> compactionProvider(CompactionService compaction) {
        @SuppressWarnings("unchecked")
        ObjectProvider<CompactionService> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(compaction);
        return p;
    }

    private ObjectProvider<ConversationStore> storeProvider(ConversationStore store) {
        @SuppressWarnings("unchecked")
        ObjectProvider<ConversationStore> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(store);
        return p;
    }

    private CompactionService compactionRecording(List<String> compacted, List<Message> received) {
        return new CompactionService() {
            @Override
            public boolean isCompactionNeeded(List<Message> messages, int measuredPromptTokens) {
                return true;
            }

            @Override
            public CompactionResult compact(List<Message> messages) {
                if (received != null) {
                    received.addAll(messages);
                }
                return CompactionResult.of(compacted, "summary", 2, 1);
            }
        };
    }

    private ConversationStore store(List<ConversationMessage> messages) {
        return new ConversationStore() {
            @Override
            public List<ConversationMessage> findByContextId(String contextId) {
                return messages;
            }

            @Override
            public void saveAll(String contextId, List<ConversationMessage> newMessages) {
            }

            @Override
            public void deleteByContextId(String contextId) {
            }
        };
    }

    private PromptCacheService service(PromptCachePort port, CompactionService compaction,
                                       ConversationStore store) {
        return new PromptCacheService(ENABLED, port,
                compactionProvider(compaction), storeProvider(store));
    }

    @Test
    void putAndGet() {
        PromptCacheService service = service(port(), null, null);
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
                compactionProvider(null), storeProvider(null));
        service.put("s1", "Hallo");
        assertThat(service.get("s1")).isNull();
        assertThat(service.size()).isEqualTo(0);
    }

    @Test
    void sessionIdsAndClear() {
        PromptCacheService service = service(port(), null, null);
        service.put("s1", "a");
        service.put("s2", "b");
        assertThat(service.sessionIds()).containsExactlyInAnyOrder("s1", "s2");
        service.clear();
        assertThat(service.size()).isEqualTo(0);
    }

    @Test
    void maybeAutoCompactBelowRatioDoesNothing() {
        List<Message> received = new ArrayList<>();
        PromptCacheService service = service(port(),
                compactionRecording(List.of("Summary"), received),
                store(List.of(new ConversationMessage("USER", "Hallo"))));

        boolean compacted = service.maybeAutoCompact("s1", 80, 100);

        assertThat(compacted).isFalse();
        assertThat(received).isEmpty();
        assertThat(service.size()).isEqualTo(0);
    }

    @Test
    void maybeAutoCompactAtRatioCompactsConversationAndRefreshesCache() {
        List<Message> received = new ArrayList<>();
        ConversationStore store = store(List.of(
                new ConversationMessage("USER", "Hallo"),
                new ConversationMessage("ASSISTANT", "Hi")));
        PromptCacheService service = service(port(),
                compactionRecording(List.of("Zusammenfassung"), received), store);

        boolean compacted = service.maybeAutoCompact("s1", 85, 100);

        assertThat(compacted).isTrue();
        assertThat(received).hasSize(2);
        assertThat(service.get("s1")).isNotNull();
        assertThat(service.get("s1").prompt()).isEqualTo("Zusammenfassung");
        assertThat(service.get("s1").tokenCount()).isGreaterThan(0);
    }

    @Test
    void maybeAutoCompactWithoutStoredMessagesReturnsFalse() {
        PromptCacheService service = service(port(),
                compactionRecording(List.of("Zusammenfassung"), null), store(List.of()));

        assertThat(service.maybeAutoCompact("s1", 90, 100)).isFalse();
        assertThat(service.size()).isEqualTo(0);
    }

    @Test
    void maybeAutoCompactWithoutCompactionServiceReturnsFalse() {
        PromptCacheService service = service(port(), null,
                store(List.of(new ConversationMessage("USER", "Hallo"))));

        assertThat(service.maybeAutoCompact("s1", 90, 100)).isFalse();
    }

    @Test
    void maybeAutoCompactWithoutConversationStoreReturnsFalse() {
        PromptCacheService service = service(port(),
                compactionRecording(List.of("Zusammenfassung"), null), null);

        assertThat(service.maybeAutoCompact("s1", 90, 100)).isFalse();
    }

    @Test
    void maybeAutoCompactDisabledReturnsFalse() {
        PromptCacheService service = new PromptCacheService(
                new PromptCacheProperties(false, 100, 0.85, true, 300), port(),
                compactionProvider(compactionRecording(List.of("Zusammenfassung"), null)),
                storeProvider(store(List.of(new ConversationMessage("USER", "Hallo")))));

        assertThat(service.maybeAutoCompact("s1", 99, 100)).isFalse();
    }

    @Test
    void prewarmIdleWithoutCompactionReturnsZero() {
        PromptCacheService service = service(port(), null, null);
        service.put("s1", "Hallo");
        assertThat(service.prewarmIdleSessions()).isEqualTo(0);
    }

    @Test
    void prewarmIdleRefreshesStaleSession() {
        PromptCachePort port = port();
        port.put("s1", new PromptCacheEntry("s1", "alt", 1, Instant.now().minusSeconds(3600)));
        PromptCacheService service = service(port,
                compactionRecording(List.of("neu"), null),
                store(List.of(new ConversationMessage("USER", "Hallo"))));

        int warmed = service.prewarmIdleSessions();

        assertThat(warmed).isEqualTo(1);
        assertThat(service.get("s1").prompt()).isEqualTo("neu");
    }
}
