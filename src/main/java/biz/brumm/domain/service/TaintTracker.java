package biz.brumm.domain.service;

import biz.brumm.config.TaintTrackingProperties;
import biz.brumm.domain.model.TaintSourceKind;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;

/**
 * Erfasst unvertrauenswuerdige Quellen im aktiven Lauf (Issue #61): Ergebnisse der Web-Tools,
 * MCP-Tool-Ergebnisse und eingehende Kanal-Inhalte. Bei deaktiviertem Feature ist jeder Aufruf
 * ein No-op. Gespeichert werden nur Art, Toolname und eine gekuerzte, redigierte Referenz.
 */
@Service
public class TaintTracker {

    /** Maximale Laenge einer gespeicherten Referenz (z. B. URL-Host, Channel-ID). */
    public static final int MAX_REFERENCE_LENGTH = 120;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CHANNEL_TOOL_NAME = "channel_inbound";

    private final TaintTrackingProperties properties;
    private final CredentialLeakGuard credentialLeakGuard;

    @Autowired
    public TaintTracker(TaintTrackingProperties properties, CredentialLeakGuard credentialLeakGuard) {
        this.properties = properties == null ? TaintTrackingProperties.defaults() : properties;
        this.credentialLeakGuard = credentialLeakGuard;
    }

    public TaintTracker(TaintTrackingProperties properties) {
        this(properties, null);
    }

    public static TaintTracker disabled() {
        return new TaintTracker(TaintTrackingProperties.defaults(), null);
    }

    public boolean isEnabled() {
        return properties.enabled();
    }

    public TaintTrackingProperties properties() {
        return properties;
    }

    /**
     * Markiert den aktiven Lauf nach einem nicht-leeren Ergebnis von {@code web_fetch} oder
     * {@code web_search} als tainted. Fuer {@code web_fetch} wird der URL-Host als Referenz
     * gespeichert, sofern er sich aus den Argumenten lesen laesst.
     */
    public void markWebResult(String toolName, String arguments) {
        if (!isEnabled() || isBlank(toolName)) {
            return;
        }
        TaintContext.markUntrusted(TaintSourceKind.WEB, toolName,
                sanitizeReference(webReference(toolName, arguments)));
    }

    /** Markiert den aktiven Lauf nach einem MCP-Tool-Ergebnis als tainted. */
    public void markMcpResult(String toolName) {
        if (!isEnabled() || isBlank(toolName)) {
            return;
        }
        TaintContext.markUntrusted(TaintSourceKind.MCP, toolName, sanitizeReference(toolName));
    }

    /** Markiert den aktiven Lauf nach einem akzeptierten eingehenden Kanal-Inhalt als tainted. */
    public void markChannelInbound(String channelId) {
        if (!isEnabled()) {
            return;
        }
        TaintContext.markUntrusted(TaintSourceKind.CHANNEL, CHANNEL_TOOL_NAME, sanitizeReference(channelId));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String webReference(String toolName, String arguments) {
        if (!"web_fetch".equals(toolName) || isBlank(arguments)) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(arguments);
            String url = node.path("url").asText("");
            return isBlank(url) ? null : URI.create(url.strip()).getHost();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String sanitizeReference(String reference) {
        if (isBlank(reference)) {
            return null;
        }
        String cleaned = reference.strip();
        if (credentialLeakGuard != null) {
            cleaned = credentialLeakGuard.redact(cleaned);
        }
        return cleaned.length() <= MAX_REFERENCE_LENGTH
                ? cleaned : cleaned.substring(0, MAX_REFERENCE_LENGTH);
    }
}
