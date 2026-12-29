package biz.brumm.config;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthPropertiesTest {

    @Test
    void defaultsAreDenyByDefault() {
        AuthProperties properties = AuthProperties.disabled();

        assertThat(properties.enabled()).isFalse();
        assertThat(properties.publicPaths()).isEmpty();
        assertThat(properties.bootstrapToken()).isNull();
        assertThat(properties.hasBootstrapToken()).isFalse();
        assertThat(properties.maxTokens()).isEqualTo(AuthProperties.DEFAULT_MAX_TOKENS);
    }

    @Test
    void publicPathMatchesExactPathAndFullSegmentsOnly() {
        AuthProperties properties = new AuthProperties(true, Set.of("/api/v1/foo"));

        assertThat(properties.matchesPublicPath("/api/v1/foo")).isTrue();
        assertThat(properties.matchesPublicPath("/api/v1/foo/bar")).isTrue();
        assertThat(properties.matchesPublicPath("/api/v1/foobar")).isFalse();
        assertThat(properties.matchesPublicPath("/api/v1/foo-bar")).isFalse();
        assertThat(properties.matchesPublicPath("/api/v1")).isFalse();
        assertThat(properties.matchesPublicPath(null)).isFalse();
    }

    @Test
    void rejectsWildcardAndInvalidPublicPaths() {
        Set<String> wildcard = Set.of("/**");
        assertThatThrownBy(() -> new AuthProperties(true, wildcard))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Ungueltiges public-path-Muster");
        Set<String> segmentWildcard = Set.of("/api/v1/*");
        assertThatThrownBy(() -> new AuthProperties(true, segmentWildcard))
                .isInstanceOf(IllegalArgumentException.class);
        Set<String> relative = Set.of("api/v1/foo");
        assertThatThrownBy(() -> new AuthProperties(true, relative))
                .isInstanceOf(IllegalArgumentException.class);
        Set<String> trailingSlash = Set.of("/api/v1/foo/");
        assertThatThrownBy(() -> new AuthProperties(true, trailingSlash))
                .isInstanceOf(IllegalArgumentException.class);
        Set<String> authPath = Set.of("/api/v1/auth/tokens");
        assertThatThrownBy(() -> new AuthProperties(true, authPath))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Auth-Endpunkte");
    }

    @Test
    void bootstrapTokenIsOptionalAndTrimmed() {
        AuthProperties blank = new AuthProperties(true, Set.of(), "   ", 5);
        AuthProperties configured = new AuthProperties(true, Set.of(), " secret ", 5);

        assertThat(blank.hasBootstrapToken()).isFalse();
        assertThat(configured.bootstrapToken()).isEqualTo("secret");
        assertThat(configured.maxTokens()).isEqualTo(5);
    }
}
