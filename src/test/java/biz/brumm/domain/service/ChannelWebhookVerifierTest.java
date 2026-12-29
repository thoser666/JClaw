package biz.brumm.domain.service;

import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.WebhookVerificationProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.Channel;
import biz.brumm.domain.model.ChannelMessage;
import biz.brumm.domain.model.ChannelType;
import biz.brumm.domain.model.WebhookRequest;
import biz.brumm.domain.port.out.ChannelAdapter;
import biz.brumm.infrastructure.adapter.out.channel.FeishuChannelAdapter;
import biz.brumm.infrastructure.adapter.out.channel.GoogleChatChannelAdapter;
import biz.brumm.infrastructure.adapter.out.channel.MattermostChannelAdapter;
import biz.brumm.infrastructure.adapter.out.channel.SynologyChatChannelAdapter;
import biz.brumm.infrastructure.adapter.out.channel.WebhookCrypto;
import biz.brumm.infrastructure.adapter.out.channel.WhatsAppChannelAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChannelWebhookVerifierTest {

    private static final Instant NOW = Instant.parse("2026-12-29T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final long NOW_MS = NOW.toEpochMilli();
    private static final long NOW_S = NOW.getEpochSecond();

    @Mock
    private ChannelService channelService;

    @Mock
    private AuditService auditService;

    private CredentialLeakGuard credentialLeakGuard;
    private ChannelWebhookVerifier verifier;

    @BeforeEach
    void setUp() {
        credentialLeakGuard = new CredentialLeakGuard(
                new GuardrailProperties(true, List.of("TOPSECRET"), List.of()), null);
        verifier = new ChannelWebhookVerifier(channelService, WebhookVerificationProperties.defaults(),
                auditService, credentialLeakGuard, new ObjectMapper(), CLOCK);
    }

    private static Channel channel(String id, ChannelType type, Map<String, Object> config) {
        return new Channel(id, "Test " + id, type, true, config, Instant.now(), Instant.now());
    }

    private void stub(String id, Channel channel, ChannelAdapter adapter) {
        when(channelService.findById(id)).thenReturn(Optional.of(channel));
        when(channelService.getAdapter(channel.type())).thenReturn(Optional.of(adapter));
    }

    private static WebhookRequest request(String body, Map<String, String> headers, String query) {
        return new WebhookRequest(body, headers, query);
    }

    private static Map<String, String> headers(String... values) {
        Map<String, String> headers = new HashMap<>();
        for (int i = 0; i + 1 < values.length; i += 2) {
            headers.put(values[i].toLowerCase(java.util.Locale.ROOT), values[i + 1]);
        }
        return headers;
    }

    private ChannelWebhookException rejection(String channelId, WebhookRequest request) {
        try {
            verifier.verifyAndParse(channelId, request);
            fail("Webhook haette abgelehnt werden muessen.");
            return null;
        } catch (ChannelWebhookException e) {
            return e;
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, String>> auditMetadata(int times) {
        ArgumentCaptor<Map<String, String>> captor = ArgumentCaptor.forClass(Map.class);
        verify(auditService, times(times)).recordBestEffort(
                eq(AuditEventTypes.CHANNEL_WEBHOOK_REJECTED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.SYSTEM_ACTOR), isNull(), anyString(), captor.capture());
        return captor.getAllValues();
    }

    private static String whatsAppBody(String messageId, String timestampSeconds) {
        return "{\"object\":\"whatsapp_business_account\",\"entry\":[{\"changes\":[{\"value\":{"
                + "\"contacts\":[{\"profile\":{\"name\":\"Max\"}}],"
                + "\"messages\":[{\"from\":\"4915\",\"id\":\"" + messageId + "\","
                + "\"timestamp\":\"" + timestampSeconds + "\","
                + "\"text\":{\"body\":\"Hallo WhatsApp\"}}]}}]}]}";
    }

    @Test
    void validRequestsAreAcceptedForAllWebhookAdapters() {
        Channel mm = channel("mm", ChannelType.MATTERMOST, Map.of("outgoingWebhookToken", "mm-secret"));
        stub("mm", mm, new MattermostChannelAdapter());
        String mmBody = "{\"token\":\"mm-secret\",\"timestamp\":" + NOW_MS + ",\"user_id\":\"u1\","
                + "\"user_name\":\"max\",\"channel_id\":\"c1\",\"post_id\":\"post-mm-1\","
                + "\"text\":\"Hallo Mattermost\"}";
        ChannelMessage mmMsg = verifier.verifyAndParse("mm", request(mmBody, Map.of(), null));
        assertThat(mmMsg.content()).isEqualTo("Hallo Mattermost");
        assertThat(mmMsg.externalId()).isEqualTo("post-mm-1");

        Channel gc = channel("gc", ChannelType.GOOGLE_CHAT, Map.of("verifyToken", "gc-secret"));
        stub("gc", gc, new GoogleChatChannelAdapter());
        String gcBody = "{\"type\":\"MESSAGE\",\"message\":{\"name\":\"spaces/A/messages/B\","
                + "\"argumentText\":\"Hallo Google\",\"sender\":{\"name\":\"users/1\"},"
                + "\"space\":{\"name\":\"spaces/A\"}}}";
        ChannelMessage gcMsg = verifier.verifyAndParse("gc", request(gcBody,
                headers("Authorization", "Bearer gc-secret", "X-Webhook-Timestamp", String.valueOf(NOW_S)), null));
        assertThat(gcMsg.content()).isEqualTo("Hallo Google");

        Channel fs = channel("fs", ChannelType.FEISHU, Map.of("verifyToken", "fs-secret"));
        stub("fs", fs, new FeishuChannelAdapter());
        String fsBody = "{\"token\":\"fs-secret\",\"type\":\"event_callback\","
                + "\"header\":{\"event_id\":\"ev-1\",\"create_time\":\"" + NOW_MS + "\"},"
                + "\"event\":{\"sender\":{\"sender_id\":{\"user_id\":\"u1\"}},"
                + "\"message\":{\"message_id\":\"om_1\",\"chat_id\":\"oc_1\","
                + "\"content\":\"{\\\"text\\\":\\\"Hallo Feishu\\\"}\",\"message_type\":\"text\"}}}";
        ChannelMessage fsMsg = verifier.verifyAndParse("fs", request(fsBody, Map.of(), null));
        assertThat(fsMsg.content()).isEqualTo("Hallo Feishu");

        Channel sc = channel("sc", ChannelType.SYNOSOLOGY_CHAT, Map.of("outgoingWebhookToken", "sc-secret"));
        stub("sc", sc, new SynologyChatChannelAdapter());
        String scBody = "{\"token\":\"sc-secret\",\"user_id\":\"u1\",\"user_name\":\"max\","
                + "\"channel_id\":\"c1\",\"text\":\"Hallo Synology\",\"post_id\":\"post-sc-1\"}";
        ChannelMessage scMsg = verifier.verifyAndParse("sc", request(scBody,
                headers("X-Webhook-Timestamp", NOW.toString()), null));
        assertThat(scMsg.content()).isEqualTo("Hallo Synology");

        Channel wa = channel("wa", ChannelType.WHATSAPP, Map.of("signingSecret", "wa-secret"));
        stub("wa", wa, new WhatsAppChannelAdapter());
        String waBody = whatsAppBody("wamid.IN1", String.valueOf(NOW_S));
        String waSignature = "sha256=" + HexFormat.of().formatHex(
                WebhookCrypto.hmacSha256("wa-secret", waBody.getBytes(StandardCharsets.UTF_8)));
        ChannelMessage waMsg = verifier.verifyAndParse("wa", request(waBody,
                headers("X-Hub-Signature-256", waSignature), null));
        assertThat(waMsg.content()).isEqualTo("Hallo WhatsApp");
        verifyNoInteractions(auditService);
    }

    @Test
    void invalidTokenOrSignatureIsRejectedForAllWebhookAdapters() {
        Channel mm = channel("mm", ChannelType.MATTERMOST, Map.of("outgoingWebhookToken", "mm-secret"));
        stub("mm", mm, new MattermostChannelAdapter());
        assertThat(rejection("mm", request("{\"token\":\"wrong\",\"timestamp\":" + NOW_MS
                + ",\"text\":\"Hallo\"}", Map.of(), null)).httpStatus()).isEqualTo(401);

        Channel gc = channel("gc", ChannelType.GOOGLE_CHAT, Map.of("verifyToken", "gc-secret"));
        stub("gc", gc, new GoogleChatChannelAdapter());
        assertThat(rejection("gc", request("{\"message\":{\"text\":\"Hallo\"}}",
                headers("Authorization", "Bearer wrong", "X-Webhook-Timestamp", String.valueOf(NOW_S)),
                null)).httpStatus()).isEqualTo(401);

        Channel fs = channel("fs", ChannelType.FEISHU, Map.of("verifyToken", "fs-secret"));
        stub("fs", fs, new FeishuChannelAdapter());
        assertThat(rejection("fs", request("{\"token\":\"wrong\",\"type\":\"event_callback\"}",
                headers("X-Webhook-Timestamp", String.valueOf(NOW_S)), null)).httpStatus()).isEqualTo(401);

        Channel sc = channel("sc", ChannelType.SYNOSOLOGY_CHAT, Map.of("outgoingWebhookToken", "sc-secret"));
        stub("sc", sc, new SynologyChatChannelAdapter());
        assertThat(rejection("sc", request("{\"token\":\"wrong\",\"text\":\"Hallo\"}",
                headers("X-Webhook-Timestamp", String.valueOf(NOW_S)), null)).httpStatus()).isEqualTo(401);

        Channel wa = channel("wa", ChannelType.WHATSAPP, Map.of("signingSecret", "wa-secret"));
        stub("wa", wa, new WhatsAppChannelAdapter());
        String waBody = whatsAppBody("wamid.IN1", String.valueOf(NOW_S));
        assertThat(rejection("wa", request(waBody,
                headers("X-Hub-Signature-256", "sha256=00"), null)).httpStatus()).isEqualTo(401);

        List<Map<String, String>> metadata = auditMetadata(5);
        assertThat(metadata).extracting(m -> m.get("reason"))
                .containsExactly("invalid_token", "invalid_token", "invalid_token",
                        "invalid_token", "invalid_signature");
    }

    @Test
    void missingSecretIsFailClosedForAllWebhookAdapters() {
        Channel mm = channel("mm", ChannelType.MATTERMOST, Map.of());
        stub("mm", mm, new MattermostChannelAdapter());
        assertThat(rejection("mm", request("{\"token\":\"anything\"}", Map.of(), null)).httpStatus())
                .isEqualTo(403);

        Channel gc = channel("gc", ChannelType.GOOGLE_CHAT, Map.of());
        stub("gc", gc, new GoogleChatChannelAdapter());
        assertThat(rejection("gc", request("{\"token\":\"anything\"}", Map.of(), null)).httpStatus())
                .isEqualTo(403);

        Channel fs = channel("fs", ChannelType.FEISHU, Map.of());
        stub("fs", fs, new FeishuChannelAdapter());
        assertThat(rejection("fs", request("{\"token\":\"anything\"}", Map.of(), null)).httpStatus())
                .isEqualTo(403);

        Channel sc = channel("sc", ChannelType.SYNOSOLOGY_CHAT, Map.of());
        stub("sc", sc, new SynologyChatChannelAdapter());
        assertThat(rejection("sc", request("{\"token\":\"anything\"}", Map.of(), null)).httpStatus())
                .isEqualTo(403);

        Channel wa = channel("wa", ChannelType.WHATSAPP, Map.of());
        stub("wa", wa, new WhatsAppChannelAdapter());
        assertThat(rejection("wa", request("{}", headers("X-Hub-Signature-256", "sha256=00"), null))
                .httpStatus()).isEqualTo(403);

        assertThat(auditMetadata(5)).allSatisfy(meta ->
                assertThat(meta.get("reason")).isEqualTo("secret_not_configured"));
    }

    @Test
    void missingCredentialsAreRejectedForAllWebhookAdapters() {
        Channel mm = channel("mm", ChannelType.MATTERMOST, Map.of("outgoingWebhookToken", "mm-secret"));
        stub("mm", mm, new MattermostChannelAdapter());
        assertThat(rejection("mm", request("{\"timestamp\":" + NOW_MS + ",\"text\":\"Hallo\"}",
                Map.of(), null)).httpStatus()).isEqualTo(401);

        Channel gc = channel("gc", ChannelType.GOOGLE_CHAT, Map.of("verifyToken", "gc-secret"));
        stub("gc", gc, new GoogleChatChannelAdapter());
        assertThat(rejection("gc", request("{\"message\":{\"text\":\"Hallo\"}}", Map.of(), null))
                .httpStatus()).isEqualTo(401);

        Channel fs = channel("fs", ChannelType.FEISHU, Map.of("verifyToken", "fs-secret"));
        stub("fs", fs, new FeishuChannelAdapter());
        assertThat(rejection("fs", request("{\"type\":\"event_callback\"}",
                headers("X-Webhook-Timestamp", String.valueOf(NOW_S)), null)).httpStatus()).isEqualTo(401);

        Channel sc = channel("sc", ChannelType.SYNOSOLOGY_CHAT, Map.of("outgoingWebhookToken", "sc-secret"));
        stub("sc", sc, new SynologyChatChannelAdapter());
        assertThat(rejection("sc", request("{\"text\":\"Hallo\"}",
                headers("X-Webhook-Timestamp", String.valueOf(NOW_S)), null)).httpStatus()).isEqualTo(401);

        Channel wa = channel("wa", ChannelType.WHATSAPP, Map.of("signingSecret", "wa-secret"));
        stub("wa", wa, new WhatsAppChannelAdapter());
        assertThat(rejection("wa", request(whatsAppBody("wamid.IN1", String.valueOf(NOW_S)),
                Map.of(), null)).httpStatus()).isEqualTo(401);

        List<Map<String, String>> metadata = auditMetadata(5);
        assertThat(metadata).extracting(m -> m.get("reason"))
                .containsExactly("missing_token", "missing_token", "missing_token",
                        "missing_token", "missing_signature");
    }

    @Test
    void googleChatAcceptsTokenFromQueryAndWebhookTokenHeader() {
        Channel gc = channel("gc", ChannelType.GOOGLE_CHAT, Map.of("verifyToken", "gc-secret"));
        stub("gc", gc, new GoogleChatChannelAdapter());
        String body = "{\"message\":{\"name\":\"spaces/A/messages/B\",\"text\":\"Hallo\"}}";

        ChannelMessage withQuery = verifier.verifyAndParse("gc", request(body,
                headers("X-Webhook-Timestamp", String.valueOf(NOW_S)), "token=gc-secret"));
        assertThat(withQuery.content()).isEqualTo("Hallo");

        ChannelMessage withHeader = verifier.verifyAndParse("gc", request(
                body.replace("messages/B", "messages/C"),
                headers("X-Webhook-Token", "gc-secret", "X-Webhook-Timestamp", String.valueOf(NOW_S)), null));
        assertThat(withHeader.content()).isEqualTo("Hallo");
    }

    @Test
    void replayOfProcessedEventOrMessageIdIsRejected() {
        Channel mm = channel("mm", ChannelType.MATTERMOST, Map.of("outgoingWebhookToken", "mm-secret"));
        stub("mm", mm, new MattermostChannelAdapter());
        String body = "{\"token\":\"mm-secret\",\"timestamp\":" + NOW_MS
                + ",\"post_id\":\"post-1\",\"text\":\"Hallo\"}";

        verifier.verifyAndParse("mm", request(body, Map.of(), null));
        ChannelWebhookException replay = rejection("mm", request(body, Map.of(), null));

        assertThat(replay.httpStatus()).isEqualTo(403);
        assertThat(auditMetadata(1).get(0)).containsEntry("reason", "replay")
                .containsEntry("remoteReference", "post-1");
    }

    @Test
    void replayWithoutExternalIdUsesBodyHash() {
        Channel mm = channel("mm", ChannelType.MATTERMOST, Map.of("outgoingWebhookToken", "mm-secret"));
        stub("mm", mm, new MattermostChannelAdapter());
        String body = "{\"token\":\"mm-secret\",\"timestamp\":" + NOW_MS + ",\"text\":\"Hallo\"}";

        verifier.verifyAndParse("mm", request(body, Map.of(), null));
        assertThat(rejection("mm", request(body, Map.of(), null)).httpStatus()).isEqualTo(403);
    }

    @Test
    void timestampOutsideToleranceOrMissingIsRejected() {
        Channel mm = channel("mm", ChannelType.MATTERMOST, Map.of("outgoingWebhookToken", "mm-secret"));
        stub("mm", mm, new MattermostChannelAdapter());
        long old = NOW.minus(Duration.ofMinutes(10)).toEpochMilli();

        assertThat(rejection("mm", request("{\"token\":\"mm-secret\",\"timestamp\":" + old
                + ",\"text\":\"Hallo\"}", Map.of(), null)).httpStatus()).isEqualTo(401);
        assertThat(rejection("mm", request("{\"token\":\"mm-secret\",\"text\":\"Hallo\"}",
                Map.of(), null)).httpStatus()).isEqualTo(401);

        List<Map<String, String>> metadata = auditMetadata(2);
        assertThat(metadata).extracting(m -> m.get("reason"))
                .containsExactly("timestamp_out_of_tolerance", "missing_timestamp");
    }

    @Test
    void truncatedOrInvalidPayloadIsRejectedWith400() {
        Channel mm = channel("mm", ChannelType.MATTERMOST, Map.of("outgoingWebhookToken", "mm-secret"));
        stub("mm", mm, new MattermostChannelAdapter());
        assertThat(rejection("mm", request("{\"token\":\"mm-secret\",\"timestamp\":" + NOW_MS + "}",
                Map.of(), null)).httpStatus()).isEqualTo(400);

        assertThat(rejection("mm", request("kein json", Map.of(), null)).httpStatus()).isEqualTo(400);
        assertThat(rejection("mm", request("[]", Map.of(), null)).httpStatus()).isEqualTo(400);
        assertThat(rejection("mm", request("", Map.of(), null)).httpStatus()).isEqualTo(400);
        assertThat(rejection(" ", request("{}", Map.of(), null)).httpStatus()).isEqualTo(400);

        assertThat(auditMetadata(5)).extracting(m -> m.get("reason"))
                .containsExactly("invalid_payload", "invalid_json", "invalid_json", "invalid_json",
                        "missing_channel_id");
    }

    @Test
    void oversizedPayloadIsRejectedBeforeParsing() {
        verifier = new ChannelWebhookVerifier(channelService,
                new WebhookVerificationProperties(WebhookVerificationProperties.Mode.REQUIRED,
                        Duration.ofMinutes(5), 10),
                auditService, credentialLeakGuard, new ObjectMapper(), CLOCK);

        ChannelWebhookException error = rejection("mm", request("{\"content\":\"zu gross\"}",
                Map.of(), null));

        assertThat(error.httpStatus()).isEqualTo(400);
        assertThat(auditMetadata(1).get(0)).containsEntry("reason", "payload_too_large");
    }

    @Test
    void channelIdInBodyMustMatchPath() {
        ChannelWebhookException error = rejection("ch-1", request(
                "{\"channelId\":\"ch-2\",\"content\":\"Hallo\"}", Map.of(), null));

        assertThat(error.httpStatus()).isEqualTo(400);
        verifyNoInteractions(channelService);
        assertThat(auditMetadata(1).get(0)).containsEntry("reason", "channel_id_mismatch");
    }

    @Test
    void unknownDisabledOrUnsupportedChannelsAreRejected() {
        when(channelService.findById("missing")).thenReturn(Optional.empty());
        assertThat(rejection("missing", request("{\"token\":\"x\"}", Map.of(), null)).httpStatus())
                .isEqualTo(404);

        Channel disabled = new Channel("off", "Off", ChannelType.MATTERMOST, false,
                Map.of("outgoingWebhookToken", "mm-secret"), Instant.now(), Instant.now());
        when(channelService.findById("off")).thenReturn(Optional.of(disabled));
        assertThat(rejection("off", request("{\"token\":\"mm-secret\"}", Map.of(), null)).httpStatus())
                .isEqualTo(403);

        Channel telegram = channel("tg", ChannelType.TELEGRAM, Map.of("token", "t"));
        when(channelService.findById("tg")).thenReturn(Optional.of(telegram));
        when(channelService.getAdapter(ChannelType.TELEGRAM)).thenReturn(Optional.of(mock(ChannelAdapter.class)));
        assertThat(rejection("tg", request("{\"content\":\"Hallo\"}", Map.of(), null)).httpStatus())
                .isEqualTo(403);

        assertThat(auditMetadata(3)).extracting(m -> m.get("reason"))
                .containsExactly("unknown_channel", "channel_disabled", "unsupported_adapter");
    }

    @Test
    void remoteReferenceIsTruncatedAndRedactedInAudit() {
        Channel mm = channel("mm", ChannelType.MATTERMOST, Map.of("outgoingWebhookToken", "mm-secret"));
        stub("mm", mm, new MattermostChannelAdapter());
        String reference = "TOPSECRET-" + "x".repeat(200);

        rejection("mm", request("{\"token\":\"wrong\",\"timestamp\":" + NOW_MS
                + ",\"post_id\":\"" + reference + "\",\"text\":\"Hallo\"}", Map.of(), null));

        Map<String, String> metadata = auditMetadata(1).get(0);
        assertThat(metadata.get("remoteReference")).doesNotContain("TOPSECRET");
        assertThat(metadata.get("remoteReference")).contains("[REDACTED]");
        assertThat(metadata.get("remoteReference")).hasSizeLessThanOrEqualTo(120);
        assertThat(metadata.keySet()).containsExactlyInAnyOrder("channelId", "reason", "remoteReference");
        assertThat(metadata).doesNotContainValue("mm-secret");
    }

    @Test
    void offModeKeepsLegacyFlowWithoutVerification() {
        verifier = new ChannelWebhookVerifier(channelService,
                new WebhookVerificationProperties(WebhookVerificationProperties.Mode.OFF,
                        Duration.ofMinutes(5), 1024),
                auditService, credentialLeakGuard, new ObjectMapper(), CLOCK);
        assertThat(verifier.isVerificationRequired()).isFalse();

        ChannelMessage message = verifier.verifyAndParse("ch-1", request(
                "{\"channelId\":\"ch-1\",\"content\":\"Hallo\",\"senderId\":\"u1\"}", Map.of(), null));
        assertThat(message.channelId()).isEqualTo("ch-1");
        assertThat(message.content()).isEqualTo("Hallo");
        assertThat(message.senderId()).isEqualTo("u1");
        verifyNoInteractions(channelService);
        verifyNoInteractions(auditService);

        assertThat(rejection("ch-1", request("{\"channelId\":\"other\",\"content\":\"Hallo\"}",
                Map.of(), null)).httpStatus()).isEqualTo(400);
        assertThat(rejection("ch-1", request("{}", Map.of(), null)).httpStatus()).isEqualTo(400);
        assertThat(auditMetadata(2)).extracting(m -> m.get("reason"))
                .containsExactly("channel_id_mismatch", "missing_content");
    }

    @Test
    void requiredModeReportsRequired() {
        assertThat(verifier.isVerificationRequired()).isTrue();
    }

    @Test
    void handlerBlocksAfterVerificationStillNeedsNoAdditionalHandlingHere() {
        Channel mm = channel("mm", ChannelType.MATTERMOST, Map.of("outgoingWebhookToken", "mm-secret"));
        stub("mm", mm, new MattermostChannelAdapter());
        verifier.verifyAndParse("mm", request("{\"token\":\"mm-secret\",\"timestamp\":" + NOW_MS
                + ",\"post_id\":\"p1\",\"text\":\"Hallo\"}", Map.of(), null));
        verify(auditService, never()).recordBestEffort(
                eq(AuditEventTypes.CHANNEL_WEBHOOK_REJECTED), eq(AuditOutcome.BLOCKED),
                anyString(), isNull(), anyString(), org.mockito.ArgumentMatchers.anyMap());
    }
}
