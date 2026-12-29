package biz.brumm.domain.service;

import biz.brumm.config.TaintTrackingProperties;
import biz.brumm.domain.model.TaintSource;
import biz.brumm.domain.model.TaintSourceKind;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Erfasst unvertrauenswürdige Quellen im aktiven Lauf (Issue #61): Ergebnisse der Web-Tools,
 * MCP-Tool-Ergebnisse und eingehende Kanal-Inhalte. Bei deaktiviertem Feature ist jeder Aufruf
 * ein No-op. Gespeichert werden nur Art, Toolname und eine gekürzte, redigierte Referenz.
 *
 * <p>Zusätzlich stellt der Tracker Taint aus einem gebundenen Gesprächsverlauf wieder her:
 * Gespeicherte Web-/MCP-Tool-Ergebnisse und persistierte Marker werden beim Laden in den
 * aktiven Lauf übernommen, ohne den vollständigen externen Inhalt zu speichern.</p>
 */
@Service
public class TaintTracker {

    /** Maximale Laenge einer gespeicherten Referenz (z. B. URL-Host, Channel-ID). */
    public static final int MAX_REFERENCE_LENGTH = 120;
    /** Metadaten-Schluessel, unter dem die Taint-Quellen einer gespeicherten Antwort liegen. */
    public static final String HISTORY_METADATA_KEY = "jclaw.taint.sources";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CHANNEL_TOOL_NAME = "channel_inbound";
    private static final Set<String> WEB_TOOL_NAMES = Set.of("web_fetch", "web_search");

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

    /**
     * Stellt den Taint-Zustand aus einem gebundenen Gespraechsverlauf wieder her (Issue #61,
     * Teil 3). Quelle sind persistierte Marker sowie gespeicherte Web- und MCP-Tool-Ergebnisse.
     * Liegt kein unvertrauenswuerdiger Inhalt im Verlauf, startet der Lauf untainted.
     */
    public void restoreFromHistory(List<Message> history, Collection<String> mcpToolNames) {
        if (!isEnabled() || history == null || history.isEmpty() || TaintContext.current() == null) {
            return;
        }
        Set<String> markerSources = restoreMarkers(history);
        restoreToolResponses(history, mcpToolNames, markerSources);
    }

    /**
     * Markiert eine zu speichernde Abschluss-Antwort mit den aktuellen Taint-Quellen, damit ein
     * spaeterer Lauf den Taint auch dann wiederherstellen kann, wenn das externe Tool-Ergebnis
     * nicht (mehr) in den gespeicherten Nachrichten enthalten ist (z. B. OpenAI-Verlauf).
     */
    public AssistantMessage tagAssistant(AssistantMessage answer) {
        if (answer == null || !isEnabled()) {
            return answer;
        }
        TaintState state = TaintContext.current();
        if (state == null || !state.isTainted()) {
            return answer;
        }
        try {
            String encoded = MAPPER.writeValueAsString(state.sources());
            Map<String, Object> metadata = new LinkedHashMap<>(answer.getMetadata());
            metadata.put(HISTORY_METADATA_KEY, encoded);
            return answer.mutate().properties(metadata).build();
        } catch (RuntimeException _) {
            return answer;
        }
    }

    private Set<String> restoreMarkers(List<Message> history) {
        Set<String> restoredKeys = new HashSet<>();
        for (Message message : history) {
            if (message != null) {
                for (TaintSource source : decodeMarker(message)) {
                    addIfMissing(source);
                    restoredKeys.add(sourceKey(source.kind(), source.toolName()));
                }
            }
        }
        return restoredKeys;
    }

    private static List<TaintSource> decodeMarker(Message message) {
        Object raw = message.getMetadata().get(HISTORY_METADATA_KEY);
        if (!(raw instanceof String encoded) || encoded.isBlank()) {
            return List.of();
        }
        try {
            TaintSource[] restored = MAPPER.readValue(encoded, TaintSource[].class);
            if (restored == null) {
                return List.of();
            }
            List<TaintSource> sources = new ArrayList<>();
            for (TaintSource source : restored) {
                if (source != null && source.kind() != null) {
                    sources.add(source);
                }
            }
            return sources;
        } catch (RuntimeException _) {
            // Unlesbarer Marker: Tool-Ergebnisse werden weiter unten ausgewertet (fail-closed).
            return List.of();
        }
    }

    private void restoreToolResponses(List<Message> history, Collection<String> mcpToolNames,
                                      Set<String> markerSources) {
        Map<String, String> argumentsById = collectToolArguments(history);
        for (Message message : history) {
            if (message instanceof ToolResponseMessage toolResponseMessage) {
                for (ToolResponseMessage.ToolResponse response : toolResponseMessage.getResponses()) {
                    restoreResponse(response, argumentsById, mcpToolNames, markerSources);
                }
            }
        }
    }

    private static Map<String, String> collectToolArguments(List<Message> history) {
        Map<String, String> argumentsById = new HashMap<>();
        for (Message message : history) {
            if (message instanceof AssistantMessage assistantMessage) {
                for (AssistantMessage.ToolCall toolCall : assistantMessage.getToolCalls()) {
                    if (toolCall.id() != null) {
                        argumentsById.put(toolCall.id(), toolCall.arguments());
                    }
                }
            }
        }
        return argumentsById;
    }

    private void restoreResponse(ToolResponseMessage.ToolResponse response, Map<String, String> argumentsById,
                                 Collection<String> mcpToolNames, Set<String> markerSources) {
        if (isBlank(response.name()) || isBlank(response.responseData())) {
            return;
        }
        if (WEB_TOOL_NAMES.contains(response.name())) {
            addRestored(TaintSourceKind.WEB, response.name(),
                    sanitizeReference(webReference(response.name(), argumentsById.get(response.id()))),
                    markerSources);
        } else if (mcpToolNames != null && mcpToolNames.contains(response.name())) {
            addRestored(TaintSourceKind.MCP, response.name(), sanitizeReference(response.name()), markerSources);
        }
    }

    private static void addRestored(TaintSourceKind kind, String toolName, String reference,
                                    Set<String> markerSources) {
        if (markerSources.contains(sourceKey(kind, toolName))) {
            return;
        }
        addIfMissing(new TaintSource(kind, toolName, Instant.now(), reference));
    }

    private static String sourceKey(TaintSourceKind kind, String toolName) {
        return kind.name() + "|" + (toolName == null ? "" : toolName);
    }

    private static void addIfMissing(TaintSource source) {
        if (source == null || source.kind() == null) {
            return;
        }
        TaintState state = TaintContext.current();
        if (state == null) {
            return;
        }
        boolean exists = state.sources().stream().anyMatch(existing ->
                existing.kind() == source.kind()
                        && Objects.equals(existing.toolName(), source.toolName())
                        && Objects.equals(existing.reference(), source.reference()));
        if (!exists) {
            state.add(source);
        }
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
        } catch (RuntimeException _) {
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
