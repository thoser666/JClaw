package biz.brumm.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

@ExtendWith(OutputCaptureExtension.class)
class AuthExposureStartupGuardTest {

    private AuthExposureStartupGuard guard(boolean authEnabled, String boundAddress,
                                           boolean remoteControl, boolean channels) {
        MockEnvironment environment = new MockEnvironment();
        if (boundAddress != null) {
            environment.withProperty("server.address", boundAddress);
        }
        return new AuthExposureStartupGuard(
                new AuthProperties(authEnabled, java.util.Set.of()),
                new RemoteControlProperties(remoteControl, true),
                new ChannelProperties(channels, 30),
                environment);
    }

    @Test
    void authEnabledStartsWithoutWarning(CapturedOutput output) {
        assertThatCode(() -> guard(true, null, false, false).afterPropertiesSet())
                .doesNotThrowAnyException();

        assertThat(output.getOut()).doesNotContain("OHNE Authentifizierung");
    }

    @Test
    void localBindWithoutRemoteFeaturesStartsWithoutWarning(CapturedOutput output) {
        assertThatCode(() -> guard(false, "127.0.0.1", false, false).afterPropertiesSet())
                .doesNotThrowAnyException();

        assertThat(output.getOut()).doesNotContain("OHNE Authentifizierung");
    }

    @Test
    void ipv6LoopbackBindWithoutRemoteFeaturesStartsWithoutWarning(CapturedOutput output) {
        assertThatCode(() -> guard(false, "::1", false, false).afterPropertiesSet())
                .doesNotThrowAnyException();

        assertThat(output.getOut()).doesNotContain("OHNE Authentifizierung");
    }

    @Test
    void nonLocalBindWithoutAuthLogsWarning(CapturedOutput output) {
        guard(false, "0.0.0.0", false, false).afterPropertiesSet();

        assertThat(output.getOut()).contains("WARN");
        assertThat(output.getOut()).contains("OHNE Authentifizierung");
        assertThat(output.getOut()).contains("jclaw.auth.enabled=true");
    }

    @Test
    void defaultBindWithoutAddressLogsWarning(CapturedOutput output) {
        guard(false, null, false, false).afterPropertiesSet();

        assertThat(output.getOut()).contains("OHNE Authentifizierung");
        assertThat(output.getOut()).contains("alle Interfaces");
    }

    @Test
    void remoteControlWithoutAuthLogsWarningEvenOnLoopback(CapturedOutput output) {
        guard(false, "127.0.0.1", true, false).afterPropertiesSet();

        assertThat(output.getOut()).contains("OHNE Authentifizierung");
        assertThat(output.getOut()).contains("Remote-Control: true");
    }

    @Test
    void channelsWithoutAuthLogsWarningEvenOnLoopback(CapturedOutput output) {
        guard(false, "127.0.0.1", false, true).afterPropertiesSet();

        assertThat(output.getOut()).contains("OHNE Authentifizierung");
        assertThat(output.getOut()).contains("Channels: true");
    }
}
