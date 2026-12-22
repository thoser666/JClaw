package biz.brumm.config;

import biz.brumm.domain.port.out.TelemetryPort;
import biz.brumm.domain.service.CredentialLeakGuard;
import biz.brumm.infrastructure.observability.OtelTelemetryFactory;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.metrics.export.MetricReader;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Verdrahtet die optionale Telemetrie (Issue #52). Bei
 * {@code jclaw.observability.otel.enabled=false} (Default) wird nur ein No-op-Port
 * registriert: kein Exporter, keine OTLP-Verbindung, keine Hintergrund-Threads.
 */
@Configuration
@EnableConfigurationProperties(ObservabilityProperties.class)
public class ObservabilityConfiguration {

    @Bean(destroyMethod = "close")
    public TelemetryPort telemetryPort(ObservabilityProperties properties,
                                       ObjectProvider<CredentialLeakGuard> credentialLeakGuard,
                                       ObjectProvider<SpanExporter> spanExporter,
                                       ObjectProvider<MetricReader> metricReader,
                                       ObjectProvider<LogRecordExporter> logRecordExporter) {
        if (!properties.otel().enabled()) {
            return TelemetryPort.noop();
        }
        return OtelTelemetryFactory.create(properties, credentialLeakGuard.getIfAvailable(),
                spanExporter.getIfAvailable(), metricReader.getIfAvailable(), logRecordExporter.getIfAvailable());
    }
}
