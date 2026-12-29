package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Konfiguration der API-Token-Authentifizierung (Issue #65).
 *
 * @param enabled        API-Token-Authentifizierung aktivieren (Deny-by-Default)
 * @param publicPaths    Oeffentliche Pfade ohne Token; exakte Pfade oder volle Segmente
 * @param bootstrapToken Optionales Bootstrap-Geheimnis fuer die erste Token-Anlage
 * @param maxTokens      Maximale Anzahl aktiver API-Tokens
 */
@ConfigurationProperties(prefix = "jclaw.auth")
public record AuthProperties(boolean enabled, Set<String> publicPaths, String bootstrapToken, int maxTokens) {

    public static final int DEFAULT_MAX_TOKENS = 100;

    @ConstructorBinding
    public AuthProperties {
        publicPaths = normalizePublicPaths(publicPaths);
        bootstrapToken = bootstrapToken == null || bootstrapToken.isBlank() ? null : bootstrapToken.strip();
        maxTokens = maxTokens <= 0 ? DEFAULT_MAX_TOKENS : maxTokens;
    }

    public AuthProperties(boolean enabled, Set<String> publicPaths) {
        this(enabled, publicPaths, null, DEFAULT_MAX_TOKENS);
    }

    public AuthProperties(boolean enabled, Set<String> publicPaths, String bootstrapToken) {
        this(enabled, publicPaths, bootstrapToken, DEFAULT_MAX_TOKENS);
    }

    public static AuthProperties disabled() {
        return new AuthProperties(false, Set.of(), null, DEFAULT_MAX_TOKENS);
    }

    /**
     * Passt einen Request-Pfad gegen die konfigurierten oeffentlichen Pfade. Ein Muster
     * {@code /api/v1/foo} passt auf {@code /api/v1/foo} und {@code /api/v1/foo/bar}, aber
     * nicht auf {@code /api/v1/foobar}.
     */
    public boolean matchesPublicPath(String requestPath) {
        if (requestPath == null || requestPath.isEmpty()) {
            return false;
        }
        for (String pattern : publicPaths) {
            if (requestPath.equals(pattern) || requestPath.startsWith(pattern + "/")) {
                return true;
            }
        }
        return false;
    }

    public boolean hasBootstrapToken() {
        return bootstrapToken != null;
    }

    private static Set<String> normalizePublicPaths(Set<String> paths) {
        if (paths == null) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (String raw : paths) {
            if (raw == null || raw.isBlank()) {
                throw new IllegalArgumentException("jclaw.auth.public-paths enthaelt einen leeren Pfad.");
            }
            String path = raw.strip();
            validatePublicPath(path);
            result.add(path);
        }
        return Set.copyOf(result);
    }

    private static void validatePublicPath(String path) {
        if (!path.startsWith("/") || path.contains("*") || path.contains("?") || path.contains("#")
                || path.contains("{") || path.contains("}") || path.contains("..") || path.contains("//")
                || path.contains("\\") || path.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(
                    "Ungueltiges public-path-Muster: '" + path + "'. Erlaubt sind exakte Pfade ohne Wildcards.");
        }
        if (path.length() > 1 && path.endsWith("/")) {
            throw new IllegalArgumentException(
                    "Ungueltiges public-path-Muster: '" + path + "'. Kein abschliessender Schraegstrich erlaubt.");
        }
        if ("/".equals(path) || "/api".equals(path) || "/api/v1".equals(path)
                || "/api/v1/auth".equals(path) || path.startsWith("/api/v1/auth/")) {
            throw new IllegalArgumentException(
                    "public-path-Muster ist zu breit oder betrifft geschuetzte Auth-Endpunkte: '" + path + "'.");
        }
    }
}
