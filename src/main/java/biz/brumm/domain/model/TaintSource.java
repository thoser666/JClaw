package biz.brumm.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Nachvollziehbare Herkunft einer Taint-Markierung. Enthaelt nie den vollstaendigen externen
 * Inhalt, sondern nur Art, Toolname, Zeitstempel und eine optionale, gekuerzte und redigierte
 * Referenz (z. B. URL-Host, Channel-ID oder MCP-Toolname).
 */
public record TaintSource(TaintSourceKind kind, String toolName, Instant timestamp, String reference) {

    public TaintSource {
        Objects.requireNonNull(kind, "Taint-Quelle darf nicht null sein.");
        toolName = toolName == null ? "" : toolName;
        timestamp = timestamp == null ? Instant.now() : timestamp;
    }
}
