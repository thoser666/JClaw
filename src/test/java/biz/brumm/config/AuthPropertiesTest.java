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
        assertThatThrownBy(() -> new AuthProperties(true, Set.of("/**")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Ungueltiges public-path-Muster");
        assertThatThrownBy(() -> new AuthProperties(true, Set.of("/api/v1/*")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AuthProperties(true, Set.of("api/v1/foo")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AuthProperties(true, Set.of("/api/v1/foo/")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AuthProperties(true, Set.of("/api/v1/auth/tokens")))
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
