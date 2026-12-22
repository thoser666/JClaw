package biz.brumm.domain.model;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AuditChainTest {

    private static final Instant BASE = Instant.parse("2026-12-22T10:00:00Z");

    @Test
    void validChainPassesVerification() {
        List<AuditEvent> events = chain(3);
        AuditAnchor anchor = anchorOf(events);

        AuditVerification verification = AuditChain.verify(anchor, events);

        assertThat(verification.valid()).isTrue();
        assertThat(verification.checkedEvents()).isEqualTo(3);
        assertThat(verification.firstSequence()).isEqualTo(1);
        assertThat(verification.lastSequence()).isEqualTo(3);
        assertThat(verification.failure()).isNull();
    }

    @Test
    void hashIsDeterministicAndSensitiveToEveryField() {
        String base = AuditChain.entryHash(1, BASE, "actor", "session", "tool.call", "target",
                "ALLOWED", "{}", AuditChain.GENESIS_HASH);

        assertThat(base)
                .hasSize(64)
                .matches("[0-9a-f]{64}")
                .isEqualTo(AuditChain.entryHash(1, BASE, "actor", "session", "tool.call", "target",
                        "ALLOWED", "{}", AuditChain.GENESIS_HASH))
                .isNotEqualTo(AuditChain.entryHash(2, BASE, "actor", "session", "tool.call", "target",
                        "ALLOWED", "{}", AuditChain.GENESIS_HASH))
                .isNotEqualTo(AuditChain.entryHash(1, BASE.plusSeconds(1), "actor", "session",
                        "tool.call", "target", "ALLOWED", "{}", AuditChain.GENESIS_HASH))
                .isNotEqualTo(AuditChain.entryHash(1, BASE, "other", "session", "tool.call", "target",
                        "ALLOWED", "{}", AuditChain.GENESIS_HASH))
                .isNotEqualTo(AuditChain.entryHash(1, BASE, "actor", "other", "tool.call", "target",
                        "ALLOWED", "{}", AuditChain.GENESIS_HASH))
                .isNotEqualTo(AuditChain.entryHash(1, BASE, "actor", "session", "other", "target",
                        "ALLOWED", "{}", AuditChain.GENESIS_HASH))
                .isNotEqualTo(AuditChain.entryHash(1, BASE, "actor", "session", "tool.call", "other",
                        "ALLOWED", "{}", AuditChain.GENESIS_HASH))
                .isNotEqualTo(AuditChain.entryHash(1, BASE, "actor", "session", "tool.call", "target",
                        "BLOCKED", "{}", AuditChain.GENESIS_HASH))
                .isNotEqualTo(AuditChain.entryHash(1, BASE, "actor", "session", "tool.call", "target",
                        "ALLOWED", "{\"k\":\"v\"}", AuditChain.GENESIS_HASH))
                .isNotEqualTo(AuditChain.entryHash(1, BASE, "actor", "session", "tool.call", "target",
                        "ALLOWED", "{}", "1".repeat(64)))
                .isNotEqualTo(AuditChain.entryHash(1, BASE, null, null, "tool.call", null,
                        "ALLOWED", null, AuditChain.GENESIS_HASH))
                .isNotEqualTo(AuditChain.entryHash(1, BASE.plusNanos(1_000), "actor", "session",
                        "tool.call", "target", "ALLOWED", "{}", AuditChain.GENESIS_HASH));
    }

    @Test
    void tamperedEventDetected() {
        List<AuditEvent> events = chain(3);
        AuditEvent original = events.get(1);
        events.set(1, new AuditEvent(original.sequence(), original.timestamp(), original.actor(),
                original.sessionId(), original.eventType(), "manipuliert", original.outcome(),
                original.metadataJson(), original.prevHash(), original.entryHash()));

        AuditVerification verification = AuditChain.verify(anchorOf(events), events);

        assertThat(verification.valid()).isFalse();
        assertThat(verification.failure()).contains("Manipulation").contains("2");
        assertThat(verification.checkedEvents()).isEqualTo(1);
    }

    @Test
    void deletedMiddleEventDetected() {
        List<AuditEvent> events = chain(3);
        events.remove(1);

        AuditVerification verification = AuditChain.verify(anchorOf(events), events);

        assertThat(verification.valid()).isFalse();
        assertThat(verification.failure()).contains("Sequenzluecke");
    }

    @Test
    void reorderedEventsDetected() {
        List<AuditEvent> events = chain(3);
        AuditEvent second = events.get(1);
        events.set(1, events.get(2));
        events.set(2, second);

        AuditVerification verification = AuditChain.verify(anchorOf(events), events);

        assertThat(verification.valid()).isFalse();
        assertThat(verification.failure()).contains("Sequenzluecke");
    }

    @Test
    void truncatedTailDetectedByAnchor() {
        List<AuditEvent> events = chain(3);
        AuditAnchor anchor = anchorOf(events);
        events.remove(2);

        AuditVerification verification = AuditChain.verify(anchor, events);

        assertThat(verification.valid()).isFalse();
        assertThat(verification.failure()).contains("fehlen am Ende").contains("3");
    }

    @Test
    void extraEventBehindAnchorDetected() {
        List<AuditEvent> events = chain(3);
        AuditAnchor olderAnchor = anchorOf(events.subList(0, 2));

        AuditVerification verification = AuditChain.verify(olderAnchor, events);

        assertThat(verification.valid()).isFalse();
        assertThat(verification.failure()).contains("Unerwartete Ereignisse");
    }

    @Test
    void tamperedAnchorDetected() {
        List<AuditEvent> events = chain(3);
        AuditAnchor anchor = anchorOf(events);

        AuditVerification hashMismatch = AuditChain.verify(
                new AuditAnchor(anchor.lastSequence(), AuditChain.GENESIS_HASH, 0, AuditChain.GENESIS_HASH),
                events);
        assertThat(hashMismatch.valid()).isFalse();
        assertThat(hashMismatch.failure()).contains("Anchor-Hash");

        AuditVerification sequenceMismatch = AuditChain.verify(
                new AuditAnchor(4, anchor.lastHash(), 0, AuditChain.GENESIS_HASH), events);
        assertThat(sequenceMismatch.valid()).isFalse();
        assertThat(sequenceMismatch.failure()).contains("fehlen am Ende");

        AuditVerification invalidHash = AuditChain.verify(
                new AuditAnchor(anchor.lastSequence(), "kein-hash", 0, AuditChain.GENESIS_HASH), events);
        assertThat(invalidHash.valid()).isFalse();
        assertThat(invalidHash.failure()).contains("ungueltige Hashes");

        AuditVerification invalidBounds = AuditChain.verify(
                new AuditAnchor(2, anchor.lastHash(), 3, AuditChain.GENESIS_HASH), events);
        assertThat(invalidBounds.valid()).isFalse();
        assertThat(invalidBounds.failure()).contains("ungueltige Sequenzgrenzen");

        AuditVerification missingAnchor = AuditChain.verify(null, events);
        assertThat(missingAnchor.valid()).isFalse();
        assertThat(missingAnchor.failure()).contains("Anchor fehlt");
    }

    @Test
    void invalidOutcomeIsDetectedAsManipulation() {
        List<AuditEvent> events = chain(2);
        AuditEvent original = events.get(0);
        events.set(0, new AuditEvent(original.sequence(), original.timestamp(), original.actor(),
                original.sessionId(), original.eventType(), original.target(), null,
                original.metadataJson(), original.prevHash(), original.entryHash()));

        AuditVerification verification = AuditChain.verify(anchorOf(events), events);

        assertThat(verification.valid()).isFalse();
        assertThat(verification.failure()).contains("Manipulation");
    }

    @Test
    void emptyChainIsValidForGenesisAnchorOnly() {
        AuditVerification genesis = AuditChain.verify(AuditAnchor.genesis(), List.of());
        assertThat(genesis.valid()).isTrue();
        assertThat(genesis.checkedEvents()).isZero();

        List<AuditEvent> events = chain(2);
        AuditAnchor anchor = anchorOf(events);
        AuditVerification truncatedAll = AuditChain.verify(anchor, List.of());
        assertThat(truncatedAll.valid()).isFalse();
        assertThat(truncatedAll.failure()).contains("fehlen am Ende");
    }

    @Test
    void chainRemainsValidAfterPrefixWasPruned() {
        List<AuditEvent> events = chain(4);
        AuditEvent pruned = events.get(1);
        List<AuditEvent> remaining = new ArrayList<>(events.subList(2, 4));
        AuditAnchor anchor = new AuditAnchor(4, events.get(3).entryHash(), pruned.sequence(), pruned.entryHash());

        assertThat(AuditChain.verify(anchor, remaining).valid()).isTrue();

        remaining.remove(0);
        AuditVerification gap = AuditChain.verify(anchor, remaining);
        assertThat(gap.valid()).isFalse();
        assertThat(gap.failure()).contains("Sequenzluecke");
    }

    @Test
    void hashValidationRejectsMalformedValues() {
        assertThat(AuditChain.isValidHash(AuditChain.GENESIS_HASH)).isTrue();
        assertThat(AuditChain.isValidHash(null)).isFalse();
        assertThat(AuditChain.isValidHash("abc")).isFalse();
        assertThat(AuditChain.isValidHash("A".repeat(64))).isFalse();
        assertThat(AuditChain.isValidHash("g".repeat(64))).isFalse();
    }

    @Test
    void metadataJsonIsCanonicalAndRoundTripsSpecialCharacters() {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("z", "letzter");
        metadata.put("a", "Wert mit \"Quote\", \\ und \n Zeile \t tab \u0001");
        metadata.put("secret", null);

        String json = AuditMetadataJson.write(metadata);
        assertThat(json).startsWith("{\"a\":").doesNotContain("secret");
        assertThat(AuditMetadataJson.write(metadata)).isEqualTo(json);

        Map<String, String> parsed = AuditMetadataJson.parse(json);
        assertThat(parsed)
                .containsEntry("z", "letzter")
                .containsEntry("a", "Wert mit \"Quote\", \\ und \n Zeile \t tab \u0001")
                .doesNotContainKey("secret");
    }

    @Test
    void metadataJsonHandlesEmptyAndInvalidInput() {
        assertThat(AuditMetadataJson.write(null)).isEqualTo("{}");
        assertThat(AuditMetadataJson.write(Map.of())).isEqualTo("{}");
        assertThat(AuditMetadataJson.parse(null)).isEmpty();
        assertThat(AuditMetadataJson.parse("")).isEmpty();
        assertThat(AuditMetadataJson.parse("{}")).isEmpty();
        assertThat(AuditMetadataJson.parse("kein json")).isEmpty();
        assertThat(AuditMetadataJson.parse("{\"a\":\"b\"")).isEmpty();
        assertThat(AuditMetadataJson.parse("{\"a\":1}")).isEmpty();
        assertThat(AuditMetadataJson.parse("{\"a\":\"\\u12\"}")).isEmpty();
        assertThat(AuditMetadataJson.parse("{\"a\":\"\\q\"}")).isEmpty();
        assertThat(AuditMetadataJson.parse("{\"a\":\"\\uZZZZ\"}")).isEmpty();
        assertThat(AuditMetadataJson.parse("{\"a\":\"b\nd\"}")).isEmpty();
    }

    private static List<AuditEvent> chain(int count) {
        List<AuditEvent> events = new ArrayList<>();
        String prev = AuditChain.GENESIS_HASH;
        for (int i = 1; i <= count; i++) {
            Instant timestamp = BASE.plusSeconds(i);
            Map<String, String> metadata = Map.of("step", String.valueOf(i));
            String metadataJson = AuditMetadataJson.write(metadata);
            String hash = AuditChain.entryHash(i, timestamp, "system", "session-1", "tool.call", "tool-" + i,
                    AuditOutcome.ALLOWED.name(), metadataJson, prev);
            events.add(new AuditEvent(i, timestamp, "system", "session-1", "tool.call", "tool-" + i,
                    AuditOutcome.ALLOWED, metadataJson, prev, hash));
            prev = hash;
        }
        return events;
    }

    private static AuditAnchor anchorOf(List<AuditEvent> events) {
        AuditEvent last = events.get(events.size() - 1);
        return new AuditAnchor(last.sequence(), last.entryHash(), 0, AuditChain.GENESIS_HASH);
    }
}
