package biz.brumm.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RemoteControlStartupGuardTest {

    private RemoteControlStartupGuard guard(boolean enabled, boolean allowUnauthenticated,
                                            boolean authEnabled) {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("jclaw.auth.enabled", String.valueOf(authEnabled));
        return new RemoteControlStartupGuard(
                new RemoteControlProperties(enabled, allowUnauthenticated), environment);
    }

    @Test
    void disabledFeatureStartsWithoutAuth() {
        assertThatCode(() -> guard(false, false, false).afterPropertiesSet())
                .doesNotThrowAnyException();
    }

    @Test
    void enabledFeatureWithAuthStarts() {
        assertThatCode(() -> guard(true, false, true).afterPropertiesSet())
                .doesNotThrowAnyException();
    }

    @Test
    void enabledFeatureWithoutAuthRefusesToStart() {
        assertThatThrownBy(() -> guard(true, false, false).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("erfordert Authentifizierung");
    }

    @Test
    void explicitUnauthenticatedOptInStarts() {
        assertThatCode(() -> guard(true, true, false).afterPropertiesSet())
                .doesNotThrowAnyException();
    }
}
