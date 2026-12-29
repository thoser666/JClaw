package biz.brumm.domain.model;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Rohe eingehende Webhook-Anfrage (Issue #64): Body, Header und Query.
 * Header-Namen werden kleingeschrieben gespeichert, damit Anbieter-Header
 * unabhaengig von der Schreibweise gefunden werden.
 *
 * @param rawBody Roher Request-Body als UTF-8-Text
 * @param headers HTTP-Header (Namen kleingeschrieben)
 * @param query   Query-String ohne fuehrendes {@code ?} (optional)
 */
public record WebhookRequest(String rawBody, Map<String, String> headers, String query) {

    public WebhookRequest {
        rawBody = rawBody == null ? "" : rawBody;
        Map<String, String> normalized = new java.util.LinkedHashMap<>();
        if (headers != null) {
            headers.forEach((name, value) -> {
                if (name != null && value != null) {
                    normalized.put(name.toLowerCase(java.util.Locale.ROOT), value);
                }
            });
        }
        headers = Map.copyOf(normalized);
        query = query == null ? "" : query;
    }

    public byte[] rawBodyBytes() {
        return rawBody.getBytes(StandardCharsets.UTF_8);
    }

    public String header(String name) {
        if (name == null) {
            return null;
        }
        return headers.get(name.toLowerCase(java.util.Locale.ROOT));
    }

    public String queryParam(String name) {
        if (name == null || query.isBlank()) {
            return null;
        }
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            String key = eq < 0 ? part : part.substring(0, eq);
            if (key.equals(name)) {
                return eq < 0 ? "" : java.net.URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }
}
