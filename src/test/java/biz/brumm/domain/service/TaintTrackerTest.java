package biz.brumm.domain.service;

import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.TaintTrackingProperties;
import biz.brumm.domain.model.TaintSource;
import biz.brumm.domain.model.TaintSourceKind;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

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
}
