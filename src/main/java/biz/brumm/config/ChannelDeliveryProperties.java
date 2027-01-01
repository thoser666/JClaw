package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Konfiguration der dauerhaften Channel-Zustellung und Wiederaufnahme (P4-44).
 *
 * @param enabled          Hintergrund-Wiederholung aktivieren
 * @param intervalSeconds  Intervall in Sekunden zwischen Wiederholungslaeufen
 * @param maxAttempts      Maximale Zustellversuche; {@code 0} = unbegrenzt wiederholen
 * @param retryBaseSeconds Basis-Backoff in Sekunden nach einem Fehlversuch
 * @param retryMaxSeconds  Maximaler Backoff in Sekunden
 */
@ConfigurationProperties(prefix = "jclaw.channel-delivery")
public record ChannelDeliveryProperties(boolean enabled, int intervalSeconds, int maxAttempts,
                                        int retryBaseSeconds, int retryMaxSeconds) {

    public ChannelDeliveryProperties {
        if (intervalSeconds <= 0) {
            intervalSeconds = 5;
        }
        if (maxAttempts < 0) {
            maxAttempts = 0;
        }
        if (retryBaseSeconds < 0) {
            retryBaseSeconds = 5;
        }
        if (retryMaxSeconds < retryBaseSeconds) {
            retryMaxSeconds = retryBaseSeconds;
        }
    }

    public static ChannelDeliveryProperties defaults() {
        return new ChannelDeliveryProperties(true, 5, 0, 5, 300);
    }
}
