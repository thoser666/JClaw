package biz.brumm.config;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ObservabilityPropertiesTest {

    private static final String ENDPOINT = "http://collector:4318/";

    @Test
    void defaultsMatchIssueDefaults() {
        ObservabilityProperties properties = ObservabilityProperties.defaults();

        assertThat(properties.otel().enabled()).isFalse();
        assertThat(properties.otel().endpoint()).isEqualTo(ObservabilityProperties.DEFAULT_ENDPOINT);
        assertThat(properties.otel().sampleRate()).isEqualTo(1.0);
        assertThat(properties.otel().serviceName()).isEqualTo("jclaw");
        assertThat(properties.contentCapture().enabled()).isFalse();
        assertThat(properties.redaction().patterns()).isEmpty();
    }

    @Test
    void nullSectionsFallBackToDefaults() {
        ObservabilityProperties properties = new ObservabilityProperties(null, null, null);

        assertThat(properties.otel().enabled()).isFalse();
        assertThat(properties.contentCapture().enabled()).isFalse();
        assertThat(properties.redaction().patterns()).isEmpty();
    }

    @Test
    void sampleRateIsBoundedToZeroAndOne() {
        assertThat(new ObservabilityProperties.Otel(false, ENDPOINT, 5.0, "svc").sampleRate()).isEqualTo(1.0);
        assertThat(new ObservabilityProperties.Otel(false, ENDPOINT, -5.0, "svc").sampleRate()).isZero();
        assertThat(new ObservabilityProperties.Otel(false, ENDPOINT, null, "svc").sampleRate()).isEqualTo(1.0);
    }

    @Test
    void rejectsNaNServiceSampleRate() {
        assertThatThrownBy(() -> new ObservabilityProperties.Otel(false, ENDPOINT, Double.NaN, "svc"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sample-rate");
    }

    @Test
    void endpointAndServiceNameAreNormalized() {
        ObservabilityProperties.Otel otel = new ObservabilityProperties.Otel(true, "  " + ENDPOINT + "  ", 0.5, "  ");

        assertThat(otel.endpoint()).isEqualTo(ENDPOINT);
        assertThat(otel.serviceName()).isEqualTo("jclaw");
        assertThat(otel.signalEndpoint("/v1/traces")).isEqualTo("http://collector:4318/v1/traces");
        assertThat(otel.signalEndpoint("/v1/metrics")).isEqualTo("http://collector:4318/v1/metrics");
    }

    @Test
    void rejectsInvalidEndpoint() {
        assertThatThrownBy(() -> new ObservabilityProperties.Otel(true, "ftp://collector", 1.0, "jclaw"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("endpoint");
        assertThatThrownBy(() -> new ObservabilityProperties.Otel(true, "not a url", 1.0, "jclaw"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("endpoint");
    }

    @Test
    void rejectsInvalidRedactionPatternAtStartup() {
        List<String> invalidPattern = List.of("bad[");
        assertThatThrownBy(() -> new ObservabilityProperties.Redaction(invalidPattern))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Ungueltiges Redaktionsmuster")
                .hasMessageContaining("bad[");
    }

    @Test
    void filtersBlankPatternsAndKeepsConfiguredOrder() {
        ObservabilityProperties.Redaction redaction =
                new ObservabilityProperties.Redaction(Arrays.asList("custom-[0-9]+", null, "  ", "second"));

        assertThat(redaction.patterns()).containsExactly("custom-[0-9]+", "second");
    }
}
