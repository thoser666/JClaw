package biz.brumm.config;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookVerificationPropertiesTest {

    @Test
    void defaultsAreRequiredWithToleranceAndBodyLimit() {
        WebhookVerificationProperties defaults = WebhookVerificationProperties.defaults();

        assertThat(defaults.verification()).isEqualTo(WebhookVerificationProperties.Mode.REQUIRED);
        assertThat(defaults.timestampTolerance()).isEqualTo(Duration.ofMinutes(5));
        assertThat(defaults.maxBodyBytes()).isEqualTo(1_048_576);
    }

    @Test
    void nullValuesFallBackToDefaults() {
        WebhookVerificationProperties properties = new WebhookVerificationProperties(null, null, 10);

        assertThat(properties.verification()).isEqualTo(WebhookVerificationProperties.Mode.REQUIRED);
        assertThat(properties.timestampTolerance()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void rejectsInvalidToleranceAndBodyLimit() {
        assertThatThrownBy(() -> new WebhookVerificationProperties(null, Duration.ZERO, 10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timestamp-tolerance");
        assertThatThrownBy(() -> new WebhookVerificationProperties(null, Duration.ofSeconds(-1), 10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timestamp-tolerance");
        assertThatThrownBy(() -> new WebhookVerificationProperties(null, Duration.ofMinutes(1), 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-body-bytes");
    }
}
