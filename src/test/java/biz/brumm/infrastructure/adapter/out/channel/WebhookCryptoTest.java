package biz.brumm.infrastructure.adapter.out.channel;

import biz.brumm.domain.model.Channel;
import biz.brumm.domain.model.ChannelType;
import biz.brumm.domain.model.WebhookAuthResult;
import biz.brumm.domain.model.WebhookRequest;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WebhookCryptoTest {

    private static final byte[] BODY = "{\"text\":\"Hallo\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void constantTimeEqualsHandlesNullAndDifferentValues() {
        assertThat(WebhookCrypto.constantTimeEquals("abc", "abc")).isTrue();
        assertThat(WebhookCrypto.constantTimeEquals("abc", "abd")).isFalse();
        assertThat(WebhookCrypto.constantTimeEquals(null, "abc")).isFalse();
        assertThat(WebhookCrypto.constantTimeEquals("abc", null)).isFalse();
    }

    @Test
    void tokenVerificationIsFailClosedAndConstantTime() {
        assertThat(WebhookCrypto.verifyToken(null, "x").httpStatus()).isEqualTo(403);
        assertThat(WebhookCrypto.verifyToken("", "x").reason()).isEqualTo("secret_not_configured");
        assertThat(WebhookCrypto.verifyToken("secret", null).httpStatus()).isEqualTo(401);
        assertThat(WebhookCrypto.verifyToken("secret", " ").reason()).isEqualTo("missing_token");
        assertThat(WebhookCrypto.verifyToken("secret", "secret").verified()).isTrue();
        WebhookAuthResult wrong = WebhookCrypto.verifyToken("secret", "other");
        assertThat(wrong.verified()).isFalse();
        assertThat(wrong.reason()).isEqualTo("invalid_token");
    }

    @Test
    void hmacSha256VerificationAcceptsPrefixedHexAndRejectsWrongValues() {
        String hex = HexFormat.of().formatHex(WebhookCrypto.hmacSha256("signing", BODY));

        assertThat(WebhookCrypto.verifyHmacSha256("signing", "sha256=" + hex, BODY).verified()).isTrue();
        assertThat(WebhookCrypto.verifyHmacSha256("signing", hex, BODY).verified()).isTrue();
        assertThat(WebhookCrypto.verifyHmacSha256("signing", "SHA256=" + hex, BODY).verified()).isTrue();
        assertThat(WebhookCrypto.verifyHmacSha256("signing", "sha256=00", BODY).reason())
                .isEqualTo("invalid_signature");
        assertThat(WebhookCrypto.verifyHmacSha256("signing", "sha256=zz", BODY).reason())
                .isEqualTo("invalid_signature");
        assertThat(WebhookCrypto.verifyHmacSha256("signing", null, BODY).reason())
                .isEqualTo("missing_signature");
        assertThat(WebhookCrypto.verifyHmacSha256("", "sha256=" + hex, BODY).reason())
                .isEqualTo("secret_not_configured");
        assertThat(WebhookCrypto.hmacSha256("signing", null)).hasSize(32);
    }

    @Test
    void ed25519VerificationUsesRawBodyAndSupportsHexAndBase64() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
        KeyPair keyPair = generator.generateKeyPair();
        byte[] spki = keyPair.getPublic().getEncoded();
        byte[] rawPublic = new byte[32];
        System.arraycopy(spki, spki.length - 32, rawPublic, 0, 32);
        String publicHex = HexFormat.of().formatHex(rawPublic);
        String publicBase64 = Base64.getEncoder().encodeToString(rawPublic);

        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(keyPair.getPrivate());
        signer.update(BODY);
        byte[] signature = signer.sign();
        String signatureHex = HexFormat.of().formatHex(signature);
        String signatureBase64 = Base64.getEncoder().encodeToString(signature);

        assertThat(WebhookCrypto.verifyEd25519(publicHex, BODY, signatureHex)).isTrue();
        assertThat(WebhookCrypto.verifyEd25519(publicBase64, BODY, signatureBase64)).isTrue();
        assertThat(WebhookCrypto.verifyEd25519(publicHex, "other".getBytes(StandardCharsets.UTF_8), signatureHex))
                .isFalse();
        assertThat(WebhookCrypto.verifyEd25519("bad-key", BODY, signatureHex)).isFalse();
        assertThat(WebhookCrypto.verifyEd25519(publicHex, BODY, "00")).isFalse();
        assertThat(WebhookCrypto.verifyEd25519(null, BODY, null)).isFalse();
    }

    @Test
    void configSecretJsonFieldAndHeaderHelpers() {
        Channel channel = new Channel("c", "n", ChannelType.MATTERMOST, true,
                Map.of("signingSecret", " sign ", "appSecret", "app"), Instant.now(), Instant.now());
        assertThat(WebhookCrypto.configSecret(channel, "missing", "signingSecret", "appSecret")).isEqualTo(" sign ");
        assertThat(WebhookCrypto.configSecret(channel, "missing")).isNull();
        assertThat(WebhookCrypto.configSecret(null, "token")).isNull();
        Channel blank = new Channel("c", "n", ChannelType.MATTERMOST, true,
                Map.of("signingSecret", "  "), Instant.now(), Instant.now());
        assertThat(WebhookCrypto.configSecret(blank, "signingSecret")).isNull();

        ObjectMapper mapper = new ObjectMapper();
        assertThat(WebhookCrypto.jsonField(mapper, "{\"token\":\"abc\"}", "token")).isEqualTo("abc");
        assertThat(WebhookCrypto.jsonField(mapper, "{\"token\":\"\"}", "token")).isNull();
        assertThat(WebhookCrypto.jsonField(mapper, "kein json", "token")).isNull();

        assertThat(WebhookCrypto.stripAuthPrefix("Bearer abc")).isEqualTo("abc");
        assertThat(WebhookCrypto.stripAuthPrefix("Token  abc ")).isEqualTo("abc");
        assertThat(WebhookCrypto.stripAuthPrefix("  ")).isNull();
        assertThat(WebhookCrypto.stripAuthPrefix(null)).isNull();
    }

    @Test
    void webhookRequestReadsHeadersAndQueryParams() {
        WebhookRequest request = new WebhookRequest("body", Map.of("X-Webhook-Id", "id-1"),
                "token=abc%20def&empty");
        assertThat(request.header("X-Webhook-Id")).isEqualTo("id-1");
        assertThat(request.header(null)).isNull();
        assertThat(request.queryParam("token")).isEqualTo("abc def");
        assertThat(request.queryParam("empty")).isEmpty();
        assertThat(request.queryParam("missing")).isNull();
        assertThat(request.queryParam(null)).isNull();
        assertThat(new WebhookRequest(null, null, null).rawBody()).isEmpty();
        assertThat(new WebhookRequest(null, null, null).queryParam("x")).isNull();
    }
}
