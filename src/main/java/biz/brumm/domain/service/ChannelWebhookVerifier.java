package biz.brumm.domain.service;

import biz.brumm.config.WebhookVerificationProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.Channel;
import biz.brumm.domain.model.ChannelMessage;
import biz.brumm.domain.model.WebhookAuthResult;
import biz.brumm.domain.model.WebhookRequest;
import biz.brumm.domain.port.out.ChannelAdapter;
import biz.brumm.domain.port.out.WebhookChannelAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Zentrale Webhook-Verifikation vor {@link ChannelService#handleInbound(ChannelMessage)}
 * (Issue #64). Im Modus {@code required} prueft die Komponente Channel, Adapter, Token bzw.
 * Signatur ueber den rohen Body, Zeitstempel-Toleranz und Replay-Schutz. Ablehnungen werden
 * als {@code channel.webhook_rejected} auditiert, ohne Geheimnisse oder vollstaendige Inhalte.
 */
@Service
public class ChannelWebhookVerifier {

    private static final Logger log = LoggerFactory.getLogger(ChannelWebhookVerifier.class);
    private static final int MAX_REFERENCE_LENGTH = 120;
    private static final int MAX_REPLAY_ENTRIES = 10_000;
    private static final long EPOCH_MILLIS_THRESHOLD = 10_000_000_000L;

    private final ChannelService channelService;
    private final WebhookVerificationProperties properties;
    private final AuditService auditService;
    private final CredentialLeakGuard credentialLeakGuard;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Map<String, Instant> replayCache = new ConcurrentHashMap<>();

    @Autowired
    public ChannelWebhookVerifier(ChannelService channelService,
                                  WebhookVerificationProperties properties,
                                  AuditService auditService,
                                  CredentialLeakGuard credentialLeakGuard,
                                  ObjectMapper objectMapper,
                                  Clock clock) {
        this.channelService = channelService;
        this.properties = properties == null ? WebhookVerificationProperties.defaults() : properties;
        this.auditService = auditService;
        this.credentialLeakGuard = credentialLeakGuard;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public boolean isVerificationRequired() {
        return properties.verification() == WebhookVerificationProperties.Mode.REQUIRED;
    }

    /**
     * Verifiziert die Anfrage und liefert die zu speichernde eingehende Nachricht.
     * Im Modus {@code off} bleibt der bisherige generische Body-Ablauf erhalten.
     */
    public ChannelMessage verifyAndParse(String channelId, WebhookRequest request) {
        String safeChannelId = channelId == null ? "" : channelId.strip();
        WebhookRequest webhook = request == null ? new WebhookRequest("", Map.of(), "") : request;
        if (safeChannelId.isEmpty()) {
            throw reject(400, "missing_channel_id", safeChannelId, null, null,
                    "Channel-ID ist erforderlich.");
        }
        if (webhook.rawBodyBytes().length > properties.maxBodyBytes()) {
            throw reject(400, "payload_too_large", safeChannelId, null, null,
                    "Webhook-Payload ist zu gross.");
        }
        JsonNode body = parseJson(webhook.rawBody(), safeChannelId);
        String reference = extractReference(body, webhook);
        if (hasChannelIdMismatch(body, safeChannelId)) {
            throw reject(400, "channel_id_mismatch", safeChannelId, reference, body,
                    "channelId im Body passt nicht zum Pfad.");
        }
        if (!isVerificationRequired()) {
            return parseLegacy(safeChannelId, body, reference);
        }
        return verifyRequired(safeChannelId, webhook, body, reference);
    }

    private ChannelMessage verifyRequired(String channelId, WebhookRequest request, JsonNode body, String reference) {
        Channel channel = channelService.findById(channelId)
                .orElseThrow(() -> reject(404, "unknown_channel", channelId,
                        reference, body, "Channel nicht gefunden."));
        if (!channel.enabled()) {
            throw reject(403, "channel_disabled", channelId, reference, body,
                    "Channel ist deaktiviert.");
        }
        ChannelAdapter adapter = channelService.getAdapter(channel.type()).orElse(null);
        if (!(adapter instanceof WebhookChannelAdapter webhookAdapter)) {
            throw reject(403, "unsupported_adapter", channelId, reference, body,
                    "Channel-Adapter unterstuetzt keine Webhook-Verifikation.");
        }
        WebhookAuthResult auth = webhookAdapter.verifyInbound(channel, request);
        if (auth == null || !auth.verified()) {
            int status = auth == null ? 401 : auth.httpStatus();
            String reason = auth == null ? "verification_failed" : auth.reason();
            throw reject(status, reason, channelId, reference, body,
                    "Webhook-Verifikation fehlgeschlagen.");
        }
        Instant timestamp = extractTimestamp(body, request);
        if (timestamp == null) {
            throw reject(401, "missing_timestamp", channelId, reference, body,
                    "Webhook-Zeitstempel fehlt.");
        }
        Instant now = clock.instant();
        Duration skew = Duration.between(timestamp, now).abs();
        if (skew.compareTo(properties.timestampTolerance()) > 0) {
            throw reject(401, "timestamp_out_of_tolerance", channelId,
                    reference, body, "Webhook-Zeitstempel liegt ausserhalb der Toleranz.");
        }
        ChannelMessage message = webhookAdapter.inboundFromWebhook(channel, request.rawBody());
        if (message == null) {
            throw reject(400, "invalid_payload", channelId, reference, body,
                    "Webhook-Payload enthaelt keine gueltige Nachricht.");
        }
        String remoteReference = message.externalId() == null || message.externalId().isBlank()
                ? reference : message.externalId();
        String replayKey = channelId + ":"
                + (message.externalId() == null || message.externalId().isBlank()
                ? sha256Hex(request.rawBody()) : message.externalId());
        checkReplay(replayKey, now, channelId, remoteReference, body);
        return message;
    }

    private JsonNode parseJson(String rawBody, String channelId) {
        if (rawBody == null || rawBody.isBlank()) {
            throw reject(400, "invalid_json", channelId, null, null,
                    "Webhook-Payload ist leer oder kein gueltiges JSON.");
        }
        try {
            JsonNode body = objectMapper.readTree(rawBody);
            if (body == null || !body.isObject()) {
                throw reject(400, "invalid_json", channelId, null, null,
                        "Webhook-Payload ist kein JSON-Objekt.");
            }
            return body;
        } catch (JacksonException _) {
            throw reject(400, "invalid_json", channelId, null, null,
                    "Webhook-Payload ist leer oder kein gueltiges JSON.");
        }
    }

    private ChannelMessage parseLegacy(String channelId, JsonNode body, String reference) {
        String content = text(body, "content");
        if (content == null) {
            throw reject(400, "missing_content", channelId, reference, body,
                    "channelId und content sind erforderlich.");
        }
        return ChannelMessage.inbound(channelId, text(body, "externalId"), content,
                text(body, "senderId"), text(body, "senderName"),
                text(body, "threadId"), text(body, "sessionId"));
    }

    private boolean hasChannelIdMismatch(JsonNode body, String channelId) {
        JsonNode declared = body.get("channelId");
        return declared != null && declared.isTextual()
                && !declared.asText().isBlank()
                && !declared.asText().equals(channelId);
    }

    private void checkReplay(String replayKey, Instant now, String channelId, String reference, JsonNode body) {
        Instant cutoff = now.minus(properties.timestampTolerance());
        replayCache.entrySet().removeIf(entry -> entry.getValue().isBefore(cutoff));
        if (replayCache.size() >= MAX_REPLAY_ENTRIES) {
            throw reject(403, "replay_cache_full", channelId, reference, body,
                    "Webhook konnte nicht eindeutig geprueft werden.");
        }
        if (replayCache.putIfAbsent(replayKey, now) != null) {
            throw reject(403, "replay", channelId, reference, body,
                    "Webhook wurde bereits verarbeitet.");
        }
    }

    private ChannelWebhookException reject(int status, String reason, String channelId,
                                           String remoteReference, JsonNode body, String message) {
        String reference = body == null ? remoteReference : (remoteReference == null
                ? extractReference(body, null) : remoteReference);
        auditRejected(channelId, reason, reference);
        log.warn("Webhook abgelehnt ({}): HTTP {}.", reason, status);
        return new ChannelWebhookException(status, message);
    }

    private void auditRejected(String channelId, String reason, String remoteReference) {
        if (auditService == null) {
            return;
        }
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("channelId", safeReference(channelId));
        metadata.put("reason", safeReference(reason));
        metadata.put("remoteReference", safeReference(remoteReference));
        auditService.recordBestEffort(AuditEventTypes.CHANNEL_WEBHOOK_REJECTED, AuditOutcome.BLOCKED,
                AuditService.SYSTEM_ACTOR, null, safeReference(channelId), metadata);
    }

    private String extractReference(JsonNode body, WebhookRequest request) {
        if (request != null) {
            String header = firstHeader(request, "x-webhook-id", "x-webhook-event-id", "x-event-id");
            if (header != null) {
                return header;
            }
        }
        if (body == null) {
            return null;
        }
        String[] fields = {"post_id", "event_id", "eventId", "message_id", "messageId", "externalId"};
        for (String field : fields) {
            String value = text(body, field);
            if (value != null) {
                return value;
            }
        }
        String nested = firstText(body.path("event").path("message").path("message_id"),
                body.path("message").path("name"),
                body.path("header").path("event_id"),
                body.path("entry").path(0).path("changes").path(0).path("value")
                        .path("messages").path(0).path("id"));
        return nested;
    }

    private Instant extractTimestamp(JsonNode body, WebhookRequest request) {
        String header = firstHeader(request, "x-webhook-timestamp", "x-timestamp",
                "x-lark-request-timestamp", "x-mattermost-timestamp", "x-synology-timestamp");
        if (header != null) {
            return parseTimestamp(header);
        }
        JsonNode node = body.get("timestamp");
        if (node == null || node.isNull()) {
            node = body.path("header").path("create_time");
        }
        if (node.isMissingNode() || node.isNull()) {
            node = body.path("entry").path(0).path("changes").path(0).path("value")
                    .path("messages").path(0).path("timestamp");
        }
        if (node.isMissingNode() || node.isNull()) {
            node = body.path("event").path("timestamp");
        }
        if (node.isMissingNode() || node.isNull()) {
            node = body.path("message").path("createTime");
        }
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        return parseTimestamp(node.asText());
    }

    private static Instant parseTimestamp(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.strip();
        try {
            long number = Long.parseLong(value);
            if (number < 0) {
                return null;
            }
            return number >= EPOCH_MILLIS_THRESHOLD
                    ? Instant.ofEpochMilli(number) : Instant.ofEpochSecond(number);
        } catch (NumberFormatException _) {
            // Kein Zahlenwert; als ISO-8601 versuchen.
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException _) {
            return null;
        }
    }

    private String firstHeader(WebhookRequest request, String... names) {
        if (request == null) {
            return null;
        }
        for (String name : names) {
            String value = request.header(name);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static String firstText(JsonNode... nodes) {
        for (JsonNode node : nodes) {
            if (node != null && !node.isMissingNode() && !node.isNull()) {
                String value = node.asText(null);
                if (value != null && !value.isBlank()) {
                    return value;
                }
            }
        }
        return null;
    }

    private static String text(JsonNode body, String field) {
        JsonNode node = body == null ? null : body.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        return node.asText(null);
    }

    private String safeReference(String value) {
        if (value == null) {
            return "";
        }
        String safe = value.replace('\r', ' ').replace('\n', ' ').strip();
        if (credentialLeakGuard != null) {
            safe = credentialLeakGuard.redact(safe);
        }
        return safe.length() <= MAX_REFERENCE_LENGTH ? safe : safe.substring(0, MAX_REFERENCE_LENGTH);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    (value == null ? "" : value).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 ist nicht verfuegbar.", e);
        }
    }

    /** Nur fuer Tests: leert den In-Memory-Replay-Cache. */
    void clearReplayCache() {
        replayCache.clear();
    }
}
