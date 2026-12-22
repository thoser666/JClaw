package biz.brumm.infrastructure.observability;

import biz.brumm.config.ObservabilityProperties;
import biz.brumm.domain.service.CredentialLeakGuard;
import biz.brumm.domain.service.TelemetryRedactor;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter;
import io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.logs.SdkLoggerProviderBuilder;
import io.opentelemetry.sdk.logs.export.BatchLogRecordProcessor;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.logs.export.SimpleLogRecordProcessor;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.SdkMeterProviderBuilder;
import io.opentelemetry.sdk.metrics.export.MetricReader;
import io.opentelemetry.sdk.metrics.export.PeriodicMetricReader;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SdkTracerProviderBuilder;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;

/**
 * Baut die OpenTelemetry-SDK-Provider. Fuer Tests koennen In-Memory-Exporter bzw. ein
 * {@link MetricReader} injiziert werden; im Betrieb werden OTLP/HTTP-Exporter mit
 * Batch- bzw. Periodic-Processor verwendet.
 */
public final class OtelTelemetryFactory {

    private OtelTelemetryFactory() {
    }

    public static OtelTelemetry create(ObservabilityProperties properties, CredentialLeakGuard guard,
                                       SpanExporter providedSpanExporter, MetricReader providedMetricReader,
                                       LogRecordExporter providedLogExporter) {
        ObservabilityProperties.Otel otel = properties.otel();
        Resource resource = Resource.getDefault().merge(Resource.create(Attributes.of(
                AttributeKey.stringKey("service.name"), otel.serviceName())));

        SdkTracerProviderBuilder tracerBuilder = SdkTracerProvider.builder()
                .setResource(resource)
                .setSampler(Sampler.parentBased(Sampler.traceIdRatioBased(otel.sampleRate())));
        if (providedSpanExporter != null) {
            tracerBuilder.addSpanProcessor(SimpleSpanProcessor.create(providedSpanExporter));
        } else {
            OtlpHttpSpanExporter exporter = OtlpHttpSpanExporter.builder()
                    .setEndpoint(otel.signalEndpoint("/v1/traces"))
                    .build();
            tracerBuilder.addSpanProcessor(BatchSpanProcessor.builder(exporter).build());
        }
        SdkTracerProvider tracerProvider = tracerBuilder.build();

        SdkMeterProviderBuilder meterBuilder = SdkMeterProvider.builder().setResource(resource);
        if (providedMetricReader != null) {
            meterBuilder.registerMetricReader(providedMetricReader);
        } else {
            OtlpHttpMetricExporter exporter = OtlpHttpMetricExporter.builder()
                    .setEndpoint(otel.signalEndpoint("/v1/metrics"))
                    .build();
            meterBuilder.registerMetricReader(PeriodicMetricReader.builder(exporter).build());
        }
        SdkMeterProvider meterProvider = meterBuilder.build();

        SdkLoggerProviderBuilder loggerBuilder = SdkLoggerProvider.builder().setResource(resource);
        if (providedLogExporter != null) {
            loggerBuilder.addLogRecordProcessor(SimpleLogRecordProcessor.create(providedLogExporter));
        } else {
            OtlpHttpLogRecordExporter exporter = OtlpHttpLogRecordExporter.builder()
                    .setEndpoint(otel.signalEndpoint("/v1/logs"))
                    .build();
            loggerBuilder.addLogRecordProcessor(BatchLogRecordProcessor.builder(exporter).build());
        }
        SdkLoggerProvider loggerProvider = loggerBuilder.build();

        TelemetryRedactor redactor = new TelemetryRedactor(properties, guard);
        return new OtelTelemetry(tracerProvider, meterProvider, loggerProvider,
                properties.contentCapture().enabled(), redactor);
    }
}
