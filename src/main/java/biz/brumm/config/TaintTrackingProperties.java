package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Konfiguration des Taint-Trackings (Issue #61).
 *
 * @param enabled     Deny-by-Default: erst mit {@code true} werden Laeufe bei externem Inhalt
 *                    als tainted markiert.
 * @param approvalTtl Gueltigkeitsdauer einer Operator-Freigabe fuer schreibende Tool-Aufrufe.
 * @param writeTools  Optionale zusaetzliche schreibende Tools; die Standardliste bleibt schreibend.
 */
@ConfigurationProperties(prefix = "jclaw.security.taint-tracking")
public record TaintTrackingProperties(boolean enabled, Duration approvalTtl, List<String> writeTools) {

    public static final Duration DEFAULT_APPROVAL_TTL = Duration.ofMinutes(5);

    public TaintTrackingProperties {
        approvalTtl = approvalTtl == null ? DEFAULT_APPROVAL_TTL : approvalTtl;
        if (approvalTtl.isZero() || approvalTtl.isNegative()) {
            throw new IllegalArgumentException(
                    "jclaw.security.taint-tracking.approval-ttl muss positiv sein.");
        }
        writeTools = writeTools == null ? List.of() : writeTools.stream()
                .filter(Objects::nonNull)
                .map(String::strip)
                .filter(value -> !value.isEmpty())
                .toList();
    }

    public static TaintTrackingProperties defaults() {
        return new TaintTrackingProperties(false, DEFAULT_APPROVAL_TTL, List.of());
    }
}
