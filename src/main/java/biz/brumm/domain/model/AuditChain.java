package biz.brumm.domain.model;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;

/**
 * Kanonische SHA-256-Hash-Kette des Audit-Ledgers. Die Eingabe wird laengenpraefixiert
 * kodiert, damit Feldgrenzen eindeutig sind und keine zwei Ereignisse dieselbe Vorlage bilden.
 */
public final class AuditChain {

    /** Start-Hash der Kette (64 Nullzeichen). */
    public static final String GENESIS_HASH = "0".repeat(64);

    private AuditChain() {
    }

    /** Berechnet den Eintrags-Hash ueber alle kanonischen Felder inklusive Vorgaenger-Hash. */
    @SuppressWarnings("java:S107")
    public static String entryHash(long sequence, Instant timestamp, String actor, String sessionId,
                                   String eventType, String target, String outcome, String metadataJson,
                                   String prevHash) {
        StringBuilder canonical = new StringBuilder();
        appendField(canonical, Long.toString(sequence));
        appendField(canonical, timestamp == null ? null : timestamp.truncatedTo(ChronoUnit.MICROS).toString());
        appendField(canonical, actor);
        appendField(canonical, sessionId);
        appendField(canonical, eventType);
        appendField(canonical, target);
        appendField(canonical, outcome);
        appendField(canonical, metadataJson);
        appendField(canonical, prevHash);
        return sha256Hex(canonical.toString());
    }

    /**
     * Prueft die vollstaendige Kette gegen den gespeicherten Anchor. Erkannt werden
     * Manipulationen, geloeschte oder fehlende Ereignisse (auch am Ende), Sequenzluecken
     * und Umordnungen.
     */
    public static AuditVerification verify(AuditAnchor anchor, List<AuditEvent> events) {
        if (anchor == null) {
            return AuditVerification.invalid(0, 0, 0, "Anchor fehlt.");
        }
        if (anchor.lastSequence() < 0 || anchor.prunedThroughSequence() < 0
                || anchor.prunedThroughSequence() > anchor.lastSequence()) {
            return AuditVerification.invalid(0, 0, 0, "Anchor enthaelt ungueltige Sequenzgrenzen.");
        }
        if (!isValidHash(anchor.lastHash()) || !isValidHash(anchor.prunedThroughHash())) {
            return AuditVerification.invalid(0, 0, 0, "Anchor enthaelt ungueltige Hashes.");
        }
        List<AuditEvent> ordered = events == null ? List.of() : events;
        long expectedSequence = anchor.prunedThroughSequence() + 1;
        String expectedPrevHash = anchor.prunedThroughHash();
        AuditEvent first = null;
        AuditEvent last = null;
        long checked = 0;

        for (AuditEvent event : ordered) {
            if (first == null) {
                first = event;
            }
            if (event.sequence() != expectedSequence) {
                return AuditVerification.invalid(checked, first.sequence(), last == null ? 0 : last.sequence(),
                        "Sequenzluecke oder fehlendes Ereignis bei Sequenz " + expectedSequence
                                + " (gefunden: " + event.sequence() + ").");
            }
            if (!expectedPrevHash.equals(event.prevHash())) {
                return AuditVerification.invalid(checked, first.sequence(), last == null ? 0 : last.sequence(),
                        "Hash-Kette unterbrochen bei Sequenz " + event.sequence() + ".");
            }
            String computed = entryHash(event.sequence(), event.timestamp(), event.actor(), event.sessionId(),
                    event.eventType(), event.target(), event.outcome() == null ? "" : event.outcome().name(),
                    event.metadataJson(), event.prevHash());
            if (!computed.equals(event.entryHash())) {
                return AuditVerification.invalid(checked, first.sequence(), last == null ? 0 : last.sequence(),
                        "Manipulation erkannt bei Sequenz " + event.sequence() + ".");
            }
            expectedPrevHash = event.entryHash();
            expectedSequence++;
            last = event;
            checked++;
        }

        if (last == null) {
            if (anchor.lastSequence() != anchor.prunedThroughSequence()
                    || !anchor.lastHash().equals(anchor.prunedThroughHash())) {
                return AuditVerification.invalid(0, 0, 0,
                        "Ereignisse fehlen am Ende (Anchor erwartet Sequenz " + anchor.lastSequence() + ").");
            }
            return AuditVerification.valid(0, 0, 0);
        }
        if (last.sequence() != anchor.lastSequence()) {
            String reason = last.sequence() < anchor.lastSequence()
                    ? "Ereignisse fehlen am Ende (Anchor erwartet Sequenz " + anchor.lastSequence()
                            + ", letzte Sequenz: " + last.sequence() + ")."
                    : "Unerwartete Ereignisse hinter dem Anchor (Anchor: " + anchor.lastSequence()
                            + ", letzte Sequenz: " + last.sequence() + ").";
            return AuditVerification.invalid(checked, first.sequence(), last.sequence(), reason);
        }
        if (!last.entryHash().equals(anchor.lastHash())) {
            return AuditVerification.invalid(checked, first.sequence(), last.sequence(),
                    "Anchor-Hash stimmt nicht mit dem letzten Ereignis ueberein.");
        }
        return AuditVerification.valid(checked, first.sequence(), last.sequence());
    }

    /** {@code true}, wenn der Wert ein gueltiger SHA-256-Hash in Kleinschreibung ist. */
    public static boolean isValidHash(String hash) {
        if (hash == null || hash.length() != 64) {
            return false;
        }
        for (int i = 0; i < hash.length(); i++) {
            char c = hash.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) {
                return false;
            }
        }
        return true;
    }

    private static void appendField(StringBuilder sb, String value) {
        if (value == null) {
            sb.append("-1:\n");
            return;
        }
        sb.append(value.length()).append(':').append(value).append('\n');
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 nicht verfuegbar", e);
        }
    }
}
