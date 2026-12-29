package biz.brumm.domain.service;

import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.TaintTrackingProperties;
import biz.brumm.domain.model.TaintSource;
import biz.brumm.domain.model.TaintSourceKind;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class TaintTrackerTest {

    private static TaintTracker tracker(boolean enabled) {
        return tracker(enabled, List.of());
    }

    private static TaintTracker tracker(boolean enabled, List<String> secrets) {
        CredentialLeakGuard leakGuard = new CredentialLeakGuard(
                new GuardrailProperties(!secrets.isEmpty(), secrets, List.of()), null);
        return new TaintTracker(new TaintTrackingProperties(enabled, null, null), leakGuard);
    }

    @Test
    void disabledTrackerIsANoOp() {
        TaintState state = new TaintState();
        TaintTracker tracker = TaintTracker.disabled();

        try (var _ = TaintContext.activate(state)) {
            tracker.markWebResult("web_fetch", "{\"url\":\"https://example.com/a\"}");
            tracker.markMcpResult("math_add");
            tracker.markChannelInbound("ch-1");
        }

        assertThat(tracker.isEnabled()).isFalse();
        assertThat(state.isTainted()).isFalse();
        assertThat(state.sources()).isEmpty();
    }

    @Test
    void webFetchResultMarksActiveRunWithHostReference() {
        TaintState state = new TaintState();
        TaintTracker tracker = tracker(true);

        try (var _ = TaintContext.activate(state)) {
            tracker.markWebResult("web_fetch", "{\"url\":\"https://example.com/page?x=1\"}");
        }

        assertThat(TaintContext.isTainted()).isFalse();
        assertThat(state.sources()).singleElement().satisfies(source -> {
            assertThat(source.kind()).isEqualTo(TaintSourceKind.WEB);
            assertThat(source.toolName()).isEqualTo("web_fetch");
            assertThat(source.reference()).isEqualTo("example.com");
            assertThat(source.timestamp()).isNotNull();
        });
    }

    @Test
    void webResultWithoutReadableUrlStoresNoReference() {
        TaintState state = new TaintState();
        TaintTracker tracker = tracker(true);

        try (var _ = TaintContext.activate(state)) {
            tracker.markWebResult("web_fetch", "kein JSON");
            tracker.markWebResult("web_search", "{\"query\":\"test\"}");
        }

        assertThat(state.sources()).hasSize(2)
                .allSatisfy(source -> {
                    assertThat(source.kind()).isEqualTo(TaintSourceKind.WEB);
                    assertThat(source.reference()).isNull();
                });
    }

    @Test
    void mcpResultMarksActiveRunAsTainted() {
        TaintState state = new TaintState();
        TaintTracker tracker = tracker(true);

        try (var _ = TaintContext.activate(state)) {
            tracker.markMcpResult("math_add");
        }

        assertThat(state.isTainted()).isTrue();
        assertThat(state.sources()).singleElement().satisfies(source -> {
            assertThat(source.kind()).isEqualTo(TaintSourceKind.MCP);
            assertThat(source.toolName()).isEqualTo("math_add");
            assertThat(source.reference()).isEqualTo("math_add");
        });
    }

    @Test
    void channelInboundMarksActiveRunAsTainted() {
        TaintState state = new TaintState();
        TaintTracker tracker = tracker(true);

        try (var _ = TaintContext.activate(state)) {
            tracker.markChannelInbound("ch-1");
        }

        assertThat(state.sources()).singleElement().satisfies(source -> {
            assertThat(source.kind()).isEqualTo(TaintSourceKind.CHANNEL);
            assertThat(source.toolName()).isEqualTo("channel_inbound");
            assertThat(source.reference()).isEqualTo("ch-1");
        });
    }

    @Test
    void referenceIsRedactedAndTruncated() {
        TaintState state = new TaintState();
        TaintTracker tracker = tracker(true, List.of("TOPSECRET"));
        String longChannel = "TOPSECRET-" + "x".repeat(200);

        try (var _ = TaintContext.activate(state)) {
            tracker.markChannelInbound(longChannel);
        }

        String reference = state.sources().get(0).reference();
        assertThat(reference).doesNotContain("TOPSECRET");
        assertThat(reference).contains("[REDACTED]");
        assertThat(reference).hasSize(TaintTracker.MAX_REFERENCE_LENGTH);
    }

    @Test
    void markWithoutActiveContextDoesNothing() {
        TaintTracker tracker = tracker(true);

        tracker.markWebResult("web_fetch", "{\"url\":\"https://example.com/a\"}");
        tracker.markMcpResult("math_add");
        tracker.markChannelInbound("ch-1");

        assertThat(TaintContext.current()).isNull();
        assertThat(TaintContext.isTainted()).isFalse();
    }

    @Test
    void inheritedStateCopiesSourcesAndKeepsParentUnchanged() {
        TaintState parent = new TaintState();
        parent.add(new TaintSource(TaintSourceKind.WEB, "web_fetch", Instant.now(), "example.com"));

        TaintState child;
        try (var _ = TaintContext.activate(parent)) {
            child = TaintContext.inheritCurrent();
            tracker(true).markMcpResult("math_add");
        }

        assertThat(child.isTainted()).isTrue();
        assertThat(child.sources()).hasSize(1);
        assertThat(child.sources().get(0).kind()).isEqualTo(TaintSourceKind.WEB);
        assertThat(parent.sources()).hasSize(2);
    }

    @Test
    void scopeRestoresPreviousState() {
        TaintState outer = new TaintState();
        TaintState inner = new TaintState();

        try (var _ = TaintContext.activate(outer)) {
            try (var _ = TaintContext.activate(inner)) {
                TaintContext.markUntrusted(TaintSourceKind.MCP, "math_add", null);
            }
            assertThat(TaintContext.current()).isSameAs(outer);
            assertThat(TaintContext.isTainted()).isFalse();
        }

        assertThat(TaintContext.current()).isNull();
    }

    @Test
    void sourceListIsBounded() {
        TaintState state = new TaintState();
        for (int i = 0; i < TaintState.MAX_SOURCES + 5; i++) {
            state.add(new TaintSource(TaintSourceKind.WEB, "web_fetch", Instant.now(), "example.com"));
        }

        assertThat(state.sources()).hasSize(TaintState.MAX_SOURCES);
    }

    @Test
    void restoreFromHistoryMarksStoredWebAndMcpResults() {
        TaintState state = new TaintState();
        TaintTracker tracker = tracker(true);
        AssistantMessage assistant = AssistantMessage.builder().content("")
                .toolCalls(List.of(
                        new AssistantMessage.ToolCall("call-1", "function", "web_fetch",
                                "{\"url\":\"https://example.com/page\"}"),
                        new AssistantMessage.ToolCall("call-2", "function", "mcp_search", "{}")))
                .build();
        List<Message> history = List.of(
                new UserMessage("Frage"),
                assistant,
                ToolResponseMessage.builder().responses(List.of(
                        new ToolResponseMessage.ToolResponse("call-1", "web_fetch", "externer Inhalt"),
                        new ToolResponseMessage.ToolResponse("call-2", "mcp_search", "MCP-Ergebnis"))).build());

        try (var _ = TaintContext.activate(state)) {
            tracker.restoreFromHistory(history, Set.of("mcp_search"));
        }

        assertThat(state.isTainted()).isTrue();
        assertThat(state.sources()).hasSize(2);
        assertThat(state.sources()).anySatisfy(source -> {
            assertThat(source.kind()).isEqualTo(TaintSourceKind.WEB);
            assertThat(source.toolName()).isEqualTo("web_fetch");
            assertThat(source.reference()).isEqualTo("example.com");
        });
        assertThat(state.sources()).anySatisfy(source -> {
            assertThat(source.kind()).isEqualTo(TaintSourceKind.MCP);
            assertThat(source.toolName()).isEqualTo("mcp_search");
            assertThat(source.reference()).isEqualTo("mcp_search");
        });
    }

    @Test
    void restoreFromHistoryLeavesCleanAndReadOnlyHistoryUntainted() {
        TaintState state = new TaintState();
        TaintTracker tracker = tracker(true);
        AssistantMessage assistant = AssistantMessage.builder().content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall(
                        "call-1", "function", "readFile", "{\"path\":\"notes.txt\"}")))
                .build();
        List<Message> history = List.of(
                new UserMessage("Lies lokal"),
                assistant,
                ToolResponseMessage.builder().responses(List.of(
                        new ToolResponseMessage.ToolResponse("call-1", "readFile", "lokaler Inhalt"))).build(),
                new AssistantMessage("Fertig"));

        try (var _ = TaintContext.activate(state)) {
            tracker.restoreFromHistory(history, Set.of("mcp_read"));
        }

        assertThat(state.isTainted()).isFalse();
        assertThat(state.sources()).isEmpty();
    }

    @Test
    void disabledTrackerDoesNotRestoreHistory() {
        TaintState state = new TaintState();
        List<Message> history = List.of(ToolResponseMessage.builder().responses(List.of(
                new ToolResponseMessage.ToolResponse("call-1", "web_fetch", "externer Inhalt"))).build());

        try (var _ = TaintContext.activate(state)) {
            TaintTracker.disabled().restoreFromHistory(history, Set.of());
        }

        assertThat(state.isTainted()).isFalse();
    }

    @Test
    void taggedAssistantRestoresMarkerWithoutStoredToolResultOrMcpConfig() {
        TaintState original = new TaintState();
        original.add(new TaintSource(TaintSourceKind.MCP, "mcp_search", Instant.now(), "mcp_search"));
        TaintTracker tracker = tracker(true);
        AssistantMessage tagged;
        try (var _ = TaintContext.activate(original)) {
            tagged = tracker.tagAssistant(new AssistantMessage("Antwort"));
        }

        assertThat(tagged.getMetadata()).containsKey(TaintTracker.HISTORY_METADATA_KEY);
        assertThat(tagged.getMetadata().get(TaintTracker.HISTORY_METADATA_KEY).toString())
                .contains("mcp_search")
                .doesNotContain("MCP-Ergebnis");

        TaintState restored = new TaintState();
        try (var _ = TaintContext.activate(restored)) {
            tracker.restoreFromHistory(List.of(new UserMessage("Weiter"), tagged), Set.of());
        }

        assertThat(restored.isTainted()).isTrue();
        assertThat(restored.sources()).singleElement().satisfies(source -> {
            assertThat(source.kind()).isEqualTo(TaintSourceKind.MCP);
            assertThat(source.toolName()).isEqualTo("mcp_search");
            assertThat(source.reference()).isEqualTo("mcp_search");
        });
    }

    @Test
    void restoreFromHistoryDeduplicatesMarkerAndStoredWebResult() {
        Instant timestamp = Instant.parse("2026-12-29T10:00:00Z");
        TaintState original = new TaintState();
        original.add(new TaintSource(TaintSourceKind.WEB, "web_fetch", timestamp, "example.com"));
        TaintTracker tracker = tracker(true);
        AssistantMessage tagged;
        try (var _ = TaintContext.activate(original)) {
            tagged = tracker.tagAssistant(new AssistantMessage("Antwort"));
        }
        AssistantMessage toolCall = AssistantMessage.builder().content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "web_fetch",
                        "{\"url\":\"https://example.com/page\"}")))
                .build();
        List<Message> history = List.of(toolCall,
                ToolResponseMessage.builder().responses(List.of(
                        new ToolResponseMessage.ToolResponse("call-1", "web_fetch", "externer Inhalt"))).build(),
                tagged);
        TaintState restored = new TaintState();

        try (var _ = TaintContext.activate(restored)) {
            tracker.restoreFromHistory(history, Set.of());
        }

        assertThat(restored.sources()).singleElement().satisfies(source -> {
            assertThat(source.kind()).isEqualTo(TaintSourceKind.WEB);
            assertThat(source.toolName()).isEqualTo("web_fetch");
            assertThat(source.reference()).isEqualTo("example.com");
        });
    }

    @Test
    void restoreFromHistorySkipsCorruptMarkersAndBlankToolResults() {
        TaintState state = new TaintState();
        TaintTracker tracker = tracker(true);
        AssistantMessage corruptMarker = AssistantMessage.builder().content("Antwort")
                .properties(Map.of(TaintTracker.HISTORY_METADATA_KEY, "{ kaputt"))
                .build();
        AssistantMessage nullMarker = AssistantMessage.builder().content("Antwort")
                .properties(Map.of(TaintTracker.HISTORY_METADATA_KEY, "null"))
                .build();
        ToolResponseMessage blankResult = ToolResponseMessage.builder().responses(List.of(
                new ToolResponseMessage.ToolResponse("call-1", "web_fetch", "   "))).build();
        List<Message> history = List.of(corruptMarker, nullMarker, blankResult);

        try (var _ = TaintContext.activate(state)) {
            tracker.restoreFromHistory(history, Set.of("mcp_search"));
        }

        assertThat(state.isTainted()).isFalse();
        assertThat(state.sources()).isEmpty();
    }

    @Test
    void restoreWithoutActiveContextIsANoOp() {
        List<Message> history = List.of(ToolResponseMessage.builder().responses(List.of(
                new ToolResponseMessage.ToolResponse("call-1", "web_fetch", "externer Inhalt"))).build());

        tracker(true).restoreFromHistory(history, Set.of());

        assertThat(TaintContext.current()).isNull();
    }
}
