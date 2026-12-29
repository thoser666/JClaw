package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Konfiguration der Webhook-Verifikation fuer eingehende Channel-Nachrichten (Issue #64).
 *
 * @param verification       {@code required} (Standard, fail-closed) oder {@code off} (expliziter
 *                           unsicherer Opt-out).
 * @param timestampTolerance Toleranz fuer Webhook-Zeitstempel und Replay-Fenster.
 * @param maxBodyBytes       Maximale Groesse des rohen Request-Bodys in Bytes.
 */
@ConfigurationProperties(prefix = "jclaw.security.webhook")
public record WebhookVerificationProperties(Mode verification, Duration timestampTolerance, int maxBodyBytes) {

    public static final Duration DEFAULT_TIMESTAMP_TOLERANCE = Duration.ofMinutes(5);
    public static final int DEFAULT_MAX_BODY_BYTES = 1_048_576;

    public enum Mode {
        REQUIRED,
        OFF
    }

    public WebhookVerificationProperties {
        verification = verification == null ? Mode.REQUIRED : verification;
        timestampTolerance = timestampTolerance == null
                ? DEFAULT_TIMESTAMP_TOLERANCE : timestampTolerance;
        if (timestampTolerance.isZero() || timestampTolerance.isNegative()) {
            throw new IllegalArgumentException(
                    "jclaw.security.webhook.timestamp-tolerance muss positiv sein.");
        }
        if (maxBodyBytes <= 0) {
            throw new IllegalArgumentException(
                    "jclaw.security.webhook.max-body-bytes muss positiv sein.");
        }
    }

    public static WebhookVerificationProperties defaults() {
        return new WebhookVerificationProperties(Mode.REQUIRED, DEFAULT_TIMESTAMP_TOLERANCE, DEFAULT_MAX_BODY_BYTES);
    }
}
