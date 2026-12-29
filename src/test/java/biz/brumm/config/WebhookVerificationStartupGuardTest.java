package biz.brumm.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

@ExtendWith(OutputCaptureExtension.class)
class WebhookVerificationStartupGuardTest {

    @Test
    void requiredModeStartsWithoutWarning(CapturedOutput output) {
        WebhookVerificationStartupGuard guard = new WebhookVerificationStartupGuard(
                WebhookVerificationProperties.defaults());

        assertThatCode(guard::afterPropertiesSet).doesNotThrowAnyException();
        assertThat(output.getOut()).doesNotContain("Webhook-Verifikation ist deaktiviert");
    }

    @Test
    void offModeLogsExplicitInsecurityWarning(CapturedOutput output) {
        WebhookVerificationStartupGuard guard = new WebhookVerificationStartupGuard(
                new WebhookVerificationProperties(WebhookVerificationProperties.Mode.OFF,
                        Duration.ofMinutes(5), 1024));

        assertThatCode(guard::afterPropertiesSet).doesNotThrowAnyException();
        assertThat(output.getOut()).contains("Webhook-Verifikation ist deaktiviert");
        assertThat(output.getOut()).contains("ohne Herkunftspruefung");
    }
}
