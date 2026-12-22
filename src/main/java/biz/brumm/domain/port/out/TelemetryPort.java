package biz.brumm.domain.port.out;

import biz.brumm.domain.model.TokenUsage;

import java.util.Map;

/**
 * Port fuer optionale Telemetrie (Trace-Spans, Metriken und strukturierte Logs).
 * <p>
 * Die Standardimplementierung ist ein No-op. Inhalte (Prompts, Completions,
 * Tool-Argumente und -Ergebnisse) werden nur ueber {@link SpanHandle#setContent}
 * und {@link #logEvent} mit Content-Map uebergeben; die Implementierung entscheidet
 * anhand von {@code jclaw.observability.content-capture.enabled}, ob sie exportiert
 * werden. Redaktion findet immer vor dem Export statt.
 */
public interface TelemetryPort extends AutoCloseable {

    SpanHandle startAgentRun();

    SpanHandle startModelCall(String provider);

    SpanHandle startToolCall(String toolName);

    void recordAgentRun(String outcome, long durationNanos, int iterations, TokenUsage usage);

    void recordModelCall(String provider, String outcome, long durationNanos, TokenUsage usage);

    void recordToolCall(String toolName, String outcome, long durationNanos);

    void logEvent(LogLevel level, String event, Map<String, Object> attributes, Map<String, String> content);

    boolean contentCaptureEnabled();

    @Override
    default void close() {
        // Standard: nichts zu schliessen
    }

    static TelemetryPort noop() {
        return Noop.INSTANCE;
    }

    /** Lebenszyklus eines Trace-Spans; muss genau einmal beendet werden. */
    interface SpanHandle extends AutoCloseable {

        void setAttribute(String key, Object value);

        /** Content-Attribut, das nur bei aktivierter Content-Erfassung exportiert wird. */
        void setContent(String key, String value);

        void setError(Throwable error);

        void end();

        @Override
        default void close() {
            end();
        }
    }

    enum LogLevel {
        INFO,
        WARN,
        ERROR
    }

    /** No-op-Implementierung ohne Exporter, Netzwerk oder Zustand. */
    final class Noop implements TelemetryPort {

        private static final Noop INSTANCE = new Noop();
        private static final SpanHandle NOOP_SPAN = new SpanHandle() {
            @Override
            public void setAttribute(String key, Object value) {
                // absichtlich leer
            }

            @Override
            public void setContent(String key, String value) {
                // absichtlich leer
            }

            @Override
            public void setError(Throwable error) {
                // absichtlich leer
            }

            @Override
            public void end() {
                // absichtlich leer
            }
        };

        private Noop() {
        }

        @Override
        public SpanHandle startAgentRun() {
            return NOOP_SPAN;
        }

        @Override
        public SpanHandle startModelCall(String provider) {
            return NOOP_SPAN;
        }

        @Override
        public SpanHandle startToolCall(String toolName) {
            return NOOP_SPAN;
        }

        @Override
        public void recordAgentRun(String outcome, long durationNanos, int iterations, TokenUsage usage) {
            // absichtlich leer
        }

        @Override
        public void recordModelCall(String provider, String outcome, long durationNanos, TokenUsage usage) {
            // absichtlich leer
        }

        @Override
        public void recordToolCall(String toolName, String outcome, long durationNanos) {
            // absichtlich leer
        }

        @Override
        public void logEvent(LogLevel level, String event, Map<String, Object> attributes,
                             Map<String, String> content) {
            // absichtlich leer
        }

        @Override
        public boolean contentCaptureEnabled() {
            return false;
        }

        @Override
        public void close() {
            // absichtlich leer
        }
    }
}
