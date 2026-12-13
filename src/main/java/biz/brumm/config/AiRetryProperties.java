package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Wiederholversuche fuer Modell-Aufrufe ({@code jclaw.ai.retry.*}).
 *
 * @param maxAttempts Gesamtzahl der Versuche, mindestens 1 (Standard 3)
 * @param backoff     Pause vor dem zweiten Versuch; sie waechst je Versuch (Standard 500 ms)
 */
@ConfigurationProperties(prefix = "jclaw.ai.retry")
public record AiRetryProperties(int maxAttempts, Duration backoff) {

    public static final int DEFAULT_MAX_ATTEMPTS = 3;
    public static final Duration DEFAULT_BACKOFF = Duration.ofMillis(500);

    public AiRetryProperties {
        if (maxAttempts < 1) {
            maxAttempts = DEFAULT_MAX_ATTEMPTS;
        }
        if (backoff == null || backoff.isNegative()) {
            backoff = DEFAULT_BACKOFF;
        }
    }
}
