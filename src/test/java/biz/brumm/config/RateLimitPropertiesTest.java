package biz.brumm.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RateLimitPropertiesTest {

    @Test
    void defaultsAreDisabledAndEmptyTrustedProxies() {
        RateLimitProperties properties = RateLimitProperties.defaults();

        assertThat(properties.enabled()).isFalse();
        assertThat(properties.api().requestsPerMinute()).isEqualTo(120);
        assertThat(properties.auth().requestsPerMinute()).isEqualTo(10);
        assertThat(properties.trustedProxies()).isEmpty();
    }

    @Test
    void nonPositiveLimitIsRejected() {
        assertThatThrownBy(() -> new RateLimitProperties.Limit(0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("positiv");
        assertThatThrownBy(() -> new RateLimitProperties.Limit(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void trustsConfiguredProxyAddressAndCidr() {
        RateLimitProperties properties = new RateLimitProperties(true,
                new RateLimitProperties.Limit(120), new RateLimitProperties.Limit(10),
                List.of("127.0.0.1", "10.0.0.0/24", "bad/99"));

        assertThat(properties.isTrustedProxy("127.0.0.1")).isTrue();
        assertThat(properties.isTrustedProxy("10.0.0.42")).isTrue();
        assertThat(properties.isTrustedProxy("10.0.1.42")).isFalse();
        assertThat(properties.isTrustedProxy("203.0.113.9")).isFalse();
        assertThat(properties.isTrustedProxy(null)).isFalse();
    }

    @Test
    void emptyTrustedProxiesIgnoresForwardedHeaderSource() {
        RateLimitProperties properties = RateLimitProperties.defaults();

        assertThat(properties.isTrustedProxy("127.0.0.1")).isFalse();
    }
}
