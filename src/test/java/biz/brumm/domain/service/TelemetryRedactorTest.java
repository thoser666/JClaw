package biz.brumm.domain.service;

import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.ObservabilityProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TelemetryRedactorTest {

    private static final String SECRET = "MEIN-TOPSECRET-123";
    private static final String REDACTED = CredentialLeakGuard.REDACTED;

    private static ObservabilityProperties properties(List<String> patterns) {
        return new ObservabilityProperties(
                new ObservabilityProperties.Otel(false, ObservabilityProperties.DEFAULT_ENDPOINT, 1.0, "jclaw"),
                new ObservabilityProperties.ContentCapture(false),
                new ObservabilityProperties.Redaction(patterns));
    }

    private static CredentialLeakGuard guard(boolean enabled) {
        return new CredentialLeakGuard(new GuardrailProperties(enabled, List.of(SECRET), List.of()), null);
    }

    @Test
    void masksKnownSecretsEvenWhenGuardrailIsDisabled() {
        TelemetryRedactor redactor = new TelemetryRedactor(properties(List.of()), guard(false));

        assertThat(redactor.redact("Token ist " + SECRET + " hier"))
                .isEqualTo("Token ist " + REDACTED + " hier");
        assertThat(redactor.redact("Token ist " + SECRET + " hier")).doesNotContain(SECRET);
    }

    @Test
    void masksKnownSecretsWhenGuardrailIsEnabled() {
        TelemetryRedactor redactor = new TelemetryRedactor(properties(List.of()), guard(true));

        assertThat(redactor.redact(SECRET)).isEqualTo(REDACTED);
    }

    @Test
    void masksBuiltInSecretPatternsWithoutConfiguredSecrets() {
        TelemetryRedactor redactor = new TelemetryRedactor(properties(List.of()), null);

        assertThat(redactor.redact("key sk-abcdefgh12345678")).isEqualTo("key " + REDACTED);
        assertThat(redactor.redact("Authorization: Bearer abcdefgh12345678"))
                .isEqualTo("Authorization: " + REDACTED);
        assertThat(redactor.redact("api_key=abc123")).isEqualTo(REDACTED);
        assertThat(redactor.redact("token: ghp_abcdefghijklmnopqrstuvwx"))
                .doesNotContain("ghp_");
        assertThat(redactor.redact("AKIAABCDEFGHIJKLMNOP")).isEqualTo(REDACTED);
    }

    @Test
    void appliesCustomRedactionPatterns() {
        TelemetryRedactor redactor = new TelemetryRedactor(properties(List.of("custom-[0-9]+")), null);

        assertThat(redactor.redact("Wert custom-123 und custom-456"))
                .isEqualTo("Wert " + REDACTED + " und " + REDACTED);
    }

    @Test
    void nullAndEmptyTextStayUnchanged() {
        TelemetryRedactor redactor = new TelemetryRedactor(null, null);

        assertThat(redactor.redact(null)).isNull();
        assertThat(redactor.redact("")).isEmpty();
        assertThat(redactor.redact("harmlos")).isEqualTo("harmlos");
    }
}
