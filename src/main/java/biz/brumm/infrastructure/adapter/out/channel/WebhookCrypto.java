package biz.brumm.infrastructure.adapter.out.channel;

import biz.brumm.domain.model.Channel;
import biz.brumm.domain.model.WebhookAuthResult;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Gemeinsame Krypto-Helfer der Webhook-Adapter (Issue #64): konstantzeitlicher
 * Token-Vergleich, HMAC-SHA256 und Ed25519 ueber den rohen Request-Body.
 */
public final class WebhookCrypto {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final byte[] ED25519_SPKI_PREFIX = HexFormat.of()
            .parseHex("302a300506032b6570032100");

    private WebhookCrypto() {
    }

    /** Konstantzeitlicher Token-Vergleich, fail-closed bei fehlendem Geheimnis. */
    public static WebhookAuthResult verifyToken(String expected, String provided) {
        if (expected == null || expected.isBlank()) {
            return WebhookAuthResult.rejected(403, "secret_not_configured");
        }
        if (provided == null || provided.isBlank()) {
            return WebhookAuthResult.rejected(401, "missing_token");
        }
        return constantTimeEquals(expected, provided)
                ? WebhookAuthResult.ok()
                : WebhookAuthResult.rejected(401, "invalid_token");
    }

    /** HMAC-SHA256 ueber den rohen Body, Header-Wert {@code sha256=<hex>} oder Hex. */
    public static WebhookAuthResult verifyHmacSha256(String secret, String headerValue, byte[] rawBody) {
        if (secret == null || secret.isBlank()) {
            return WebhookAuthResult.rejected(403, "secret_not_configured");
        }
        if (headerValue == null || headerValue.isBlank()) {
            return WebhookAuthResult.rejected(401, "missing_signature");
        }
        String value = headerValue.strip();
        if (value.regionMatches(true, 0, "sha256=", 0, 7)) {
            value = value.substring(7);
        }
        byte[] provided;
        try {
            provided = HexFormat.of().parseHex(value);
        } catch (IllegalArgumentException _) {
            return WebhookAuthResult.rejected(401, "invalid_signature");
        }
        byte[] computed = hmacSha256(secret, rawBody);
        return MessageDigest.isEqual(computed, provided)
                ? WebhookAuthResult.ok()
                : WebhookAuthResult.rejected(401, "invalid_signature");
    }

    public static byte[] hmacSha256(String secret, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return mac.doFinal(rawBody == null ? new byte[0] : rawBody);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 ist nicht verfuegbar.", e);
        }
    }

    public static boolean constantTimeEquals(String left, String right) {
        if (left == null || right == null) {
            return false;
        }
        return MessageDigest.isEqual(
                left.getBytes(StandardCharsets.UTF_8),
                right.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Ed25519-Signaturpruefung (z. B. Discord Interactions) ueber die rohen Bytes.
     * Public Key als 32-Byte-Hex oder Base64, Signatur als 64-Byte-Hex oder Base64.
     */
    public static boolean verifyEd25519(String publicKey, byte[] rawBody, String signature) {
        try {
            byte[] pub = decodeKey(publicKey, 32);
            byte[] sig = decodeKey(signature, 64);
            if (pub == null || sig == null) {
                return false;
            }
            byte[] spki = new byte[ED25519_SPKI_PREFIX.length + pub.length];
            System.arraycopy(ED25519_SPKI_PREFIX, 0, spki, 0, ED25519_SPKI_PREFIX.length);
            System.arraycopy(pub, 0, spki, ED25519_SPKI_PREFIX.length, pub.length);
            PublicKey key = KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(spki));
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(rawBody == null ? new byte[0] : rawBody);
            return verifier.verify(sig);
        } catch (GeneralSecurityException | IllegalArgumentException _) {
            return false;
        }
    }

    /** Liest das erste nicht-leere Geheimnis aus der Channel-Konfiguration. */
    public static String configSecret(Channel channel, String... keys) {
        if (channel == null || channel.config() == null) {
            return null;
        }
        for (String key : keys) {
            Object value = channel.config().get(key);
            if (value != null && !String.valueOf(value).isBlank()) {
                return String.valueOf(value);
            }
        }
        return null;
    }

    /** Liest ein Textfeld aus einem JSON-Body; {@code null} bei Fehler oder fehlendem Feld. */
    public static String jsonField(ObjectMapper mapper, String rawBody, String field) {
        try {
            JsonNode node = mapper.readTree(rawBody);
            String value = node == null ? null : node.path(field).asText(null);
            return value == null || value.isBlank() ? null : value;
        } catch (JacksonException _) {
            return null;
        }
    }

    /** Entfernt {@code Bearer}/{@code Token}-Praefix aus einem Authorization-Header. */
    public static String stripAuthPrefix(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return null;
        }
        String value = headerValue.strip();
        if (value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            value = value.substring(7).strip();
        } else if (value.regionMatches(true, 0, "Token ", 0, 6)) {
            value = value.substring(6).strip();
        }
        return value.isBlank() ? null : value;
    }

    private static byte[] decodeKey(String value, int expectedLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.strip();
        byte[] decoded;
        if (trimmed.length() == expectedLength * 2) {
            try {
                decoded = HexFormat.of().parseHex(trimmed);
            } catch (IllegalArgumentException e) {
                decoded = decodeBase64(trimmed);
            }
        } else {
            decoded = decodeBase64(trimmed);
        }
        return decoded != null && decoded.length == expectedLength ? decoded : null;
    }

    private static byte[] decodeBase64(String value) {
        try {
            return Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
