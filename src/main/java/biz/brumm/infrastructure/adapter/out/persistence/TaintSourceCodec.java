package biz.brumm.infrastructure.adapter.out.persistence;

import biz.brumm.domain.model.TaintSource;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Persistiert die Taint-Quellen einer Freigabeanfrage als JSON-Spalte (Issue #61).
 * Unlesbare Werte werden als leere Liste behandelt; die Quellen dienen nur der Nachvollziehbarkeit.
 */
final class TaintSourceCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private TaintSourceCodec() {
    }

    static String encode(List<TaintSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return "[]";
        }
        try {
            return MAPPER.writeValueAsString(sources);
        } catch (RuntimeException e) {
            return "[]";
        }
    }

    static List<TaintSource> decode(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            TaintSource[] decoded = MAPPER.readValue(json, TaintSource[].class);
            return decoded == null ? List.of() : List.of(decoded);
        } catch (RuntimeException e) {
            return List.of();
        }
    }
}
