package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.CallerContext;
import tools.jackson.databind.ObjectMapper;

/**
 * Persistiert {@link CallerContext} als JSON-Spalte ({@code caller_context}, P4-31).
 * Ein fehlender Wert steht fuer eine alte Zeile ohne gespeicherten Aufrufer; ein
 * unlesbarer Wert wirkt fail-closed.
 */
final class CallerContextCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private CallerContextCodec() {
    }

    static String encode(CallerContext context) {
        if (context == null) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(context);
        } catch (RuntimeException e) {
            return null;
        }
    }

    static CallerContext decode(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, CallerContext.class);
        } catch (RuntimeException e) {
            return CallerContext.denyAll("unlesbar");
        }
    }
}
