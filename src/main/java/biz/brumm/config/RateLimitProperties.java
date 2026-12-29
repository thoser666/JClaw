package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/**
 * Lokale Rate-Limits fuer die REST-API (Issue #65).
 *
 * @param enabled        Rate-Limits aktivieren (Deny-by-Default: No-op)
 * @param api            Allgemeines Limit fuer {@code /api/**}
 * @param auth           Strengeres Limit fuer {@code /api/v1/auth/**}
 * @param trustedProxies Quellen, deren {@code X-Forwarded-For} akzeptiert wird (leer = ignorieren)
 */
@ConfigurationProperties(prefix = "jclaw.security.rate-limit")
public record RateLimitProperties(boolean enabled, Limit api, Limit auth, List<String> trustedProxies) {

    public static final int DEFAULT_API_REQUESTS_PER_MINUTE = 120;
    public static final int DEFAULT_AUTH_REQUESTS_PER_MINUTE = 10;

    public RateLimitProperties {
        api = api == null ? new Limit(DEFAULT_API_REQUESTS_PER_MINUTE) : api;
        auth = auth == null ? new Limit(DEFAULT_AUTH_REQUESTS_PER_MINUTE) : auth;
        trustedProxies = trustedProxies == null ? List.of() : trustedProxies.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::strip)
                .toList();
    }

    public static RateLimitProperties defaults() {
        return new RateLimitProperties(false,
                new Limit(DEFAULT_API_REQUESTS_PER_MINUTE),
                new Limit(DEFAULT_AUTH_REQUESTS_PER_MINUTE),
                List.of());
    }

    /** Prueft, ob eine direkte Verbindungsadresse in {@code trusted-proxies} steht. */
    public boolean isTrustedProxy(String remoteAddress) {
        if (remoteAddress == null || remoteAddress.isBlank() || trustedProxies.isEmpty()) {
            return false;
        }
        for (String proxy : trustedProxies) {
            if (matchesProxy(proxy, remoteAddress.strip())) {
                return true;
            }
        }
        return false;
    }

    public record Limit(int requestsPerMinute) {
        public Limit {
            if (requestsPerMinute <= 0) {
                throw new IllegalArgumentException(
                        "jclaw.security.rate-limit.*.requests-per-minute muss positiv sein.");
            }
        }
    }

    private static boolean matchesProxy(String proxy, String remoteAddress) {
        try {
            int slash = proxy.indexOf('/');
            if (slash >= 0) {
                return matchesCidr(proxy.substring(0, slash), Integer.parseInt(proxy.substring(slash + 1)),
                        remoteAddress);
            }
            return InetAddress.getByName(proxy).equals(InetAddress.getByName(remoteAddress));
        } catch (RuntimeException | UnknownHostException _) {
            return false;
        }
    }

    private static boolean matchesCidr(String network, int prefix, String remoteAddress) throws
            UnknownHostException {
        byte[] networkBytes = InetAddress.getByName(network).getAddress();
        byte[] remoteBytes = InetAddress.getByName(remoteAddress).getAddress();
        if (networkBytes.length != remoteBytes.length || prefix < 0 || prefix > networkBytes.length * 8) {
            return false;
        }
        int fullBytes = prefix / 8;
        int remainingBits = prefix % 8;
        for (int i = 0; i < fullBytes; i++) {
            if (networkBytes[i] != remoteBytes[i]) {
                return false;
            }
        }
        if (remainingBits == 0) {
            return true;
        }
        int mask = 0xFF << (8 - remainingBits);
        return (networkBytes[fullBytes] & mask) == (remoteBytes[fullBytes] & mask);
    }
}
