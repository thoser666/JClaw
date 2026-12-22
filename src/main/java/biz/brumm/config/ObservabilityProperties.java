package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Optionale OpenTelemetry- und Redaktions-Konfiguration (Issue #52).
 * <p>
 * {@code enabled=false} ist der Standard und ein vollstaendiger No-op: Es wird weder
 * ein Exporter erzeugt noch eine OTLP-Verbindung aufgebaut. Die Content-Erfassung ist
 * strikt opt-in und standardmaessig aus. Ungueltige Redaktionsmuster werden beim Start
 * mit einer klaren Fehlermeldung abgelehnt.
 */
@ConfigurationProperties(prefix = "jclaw.observability")
public record ObservabilityProperties(Otel otel, ContentCapture contentCapture, Redaction redaction) {

    public static final String DEFAULT_ENDPOINT = "http://localhost:4318";
    public static final double DEFAULT_SAMPLE_RATE = 1.0;
    public static final String DEFAULT_SERVICE_NAME = "jclaw";

    public ObservabilityProperties {
        otel = otel == null ? Otel.defaults() : otel;
        contentCapture = contentCapture == null ? ContentCapture.defaults() : contentCapture;
        redaction = redaction == null ? Redaction.defaults() : redaction;
    }

    public static ObservabilityProperties defaults() {
        return new ObservabilityProperties(Otel.defaults(), ContentCapture.defaults(), Redaction.defaults());
    }

    /** OTLP/HTTP-Konfiguration. */
    public record Otel(boolean enabled, String endpoint, Double sampleRate, String serviceName) {

        public Otel {
            endpoint = endpoint == null || endpoint.isBlank() ? DEFAULT_ENDPOINT : endpoint.trim();
            validateEndpoint(endpoint);
            sampleRate = sampleRate == null ? DEFAULT_SAMPLE_RATE : sampleRate;
            if (sampleRate.isNaN()) {
                throw new IllegalArgumentException("jclaw.observability.otel.sample-rate muss eine Zahl sein.");
            }
            sampleRate = Math.max(0.0, Math.min(1.0, sampleRate));
            serviceName = serviceName == null || serviceName.isBlank() ? DEFAULT_SERVICE_NAME : serviceName.trim();
        }

        public static Otel defaults() {
            return new Otel(false, DEFAULT_ENDPOINT, DEFAULT_SAMPLE_RATE, DEFAULT_SERVICE_NAME);
        }

        /** Vollstaendiger OTLP/HTTP-Endpunkt fuer ein Signal, z. B. {@code /v1/traces}. */
        public String signalEndpoint(String path) {
            String base = endpoint;
            while (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            return base + path;
        }

        private static void validateEndpoint(String endpoint) {
            URI uri;
            try {
                uri = URI.create(endpoint);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "jclaw.observability.otel.endpoint ist ungueltig: " + endpoint, e);
            }
            boolean httpScheme = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
            if (!httpScheme || uri.getHost() == null) {
                throw new IllegalArgumentException(
                        "jclaw.observability.otel.endpoint muss eine http(s)-URL sein: " + endpoint);
            }
        }
    }

    /** Content-Erfassung ist strikt opt-in. */
    public record ContentCapture(boolean enabled) {

        public static ContentCapture defaults() {
            return new ContentCapture(false);
        }
    }

    /** Zusaetzliche Regex-Redaktionsmuster; ergaenzen die eingebaute Maskierung. */
    public record Redaction(List<String> patterns) {

        public Redaction {
            patterns = patterns == null ? List.of() : patterns.stream()
                    .filter(pattern -> pattern != null && !pattern.isBlank())
                    .map(String::trim)
                    .toList();
            for (String pattern : patterns) {
                try {
                    Pattern.compile(pattern);
                } catch (PatternSyntaxException e) {
                    throw new IllegalArgumentException(
                            "Ungueltiges Redaktionsmuster '" + pattern + "': " + e.getDescription(), e);
                }
            }
        }

        public static Redaction defaults() {
            return new Redaction(List.of());
        }
    }
}
