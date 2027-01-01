package biz.brumm.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(EnableProperties.class);

    @Test
    void defaultsAreDenyByDefaultAndNoOp() {
        SandboxProperties defaults = SandboxProperties.defaults();

        assertThat(defaults.enabled()).isFalse();
        assertThat(defaults.shell().workdirRoots()).isEmpty();
        assertThat(defaults.shell().allowCommands()).isEmpty();
        assertThat(defaults.shell().envAllowlist()).isEmpty();
    }

    @Test
    void nullShellAndNullListsAreNormalized() {
        SandboxProperties properties = new SandboxProperties(true, null);

        assertThat(properties.shell().workdirRoots()).isEmpty();
        assertThat(properties.shell().allowCommands()).isEmpty();
        assertThat(properties.shell().envAllowlist()).isEmpty();

        SandboxProperties.Shell shell = new SandboxProperties.Shell(
                Arrays.asList(" /workspace ", null, " ", ""),
                Arrays.asList(" git ", null, ""),
                Arrays.asList(" PATH ", null, " "));

        assertThat(shell.workdirRoots()).containsExactly("/workspace");
        assertThat(shell.allowCommands()).containsExactly("git");
        assertThat(shell.envAllowlist()).containsExactly("PATH");
    }

    @Test
    void bindsPropertiesFromConfiguration() {
        contextRunner
                .withPropertyValues(
                        "jclaw.security.sandbox.enabled=true",
                        "jclaw.security.sandbox.shell.workdir-roots=/srv/jclaw, /srv/other",
                        "jclaw.security.sandbox.shell.allow-commands=git, mvnw",
                        "jclaw.security.sandbox.shell.env-allowlist=PATH, MY_TOOL_HOME")
                .run(context -> {
                    SandboxProperties properties = context.getBean(SandboxProperties.class);

                    assertThat(properties.enabled()).isTrue();
                    assertThat(properties.shell().workdirRoots()).containsExactly("/srv/jclaw", "/srv/other");
                    assertThat(properties.shell().allowCommands()).containsExactly("git", "mvnw");
                    assertThat(properties.shell().envAllowlist()).containsExactly("PATH", "MY_TOOL_HOME");
                });
    }

    @Test
    void bindsDenyByDefaultWithoutConfiguration() {
        contextRunner.run(context -> {
            SandboxProperties properties = context.getBean(SandboxProperties.class);

            assertThat(properties.enabled()).isFalse();
            assertThat(properties.shell().allowCommands()).isEmpty();
            assertThat(properties.shell().workdirRoots()).isEmpty();
            assertThat(properties.shell().envAllowlist()).isEmpty();
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SandboxProperties.class)
    static class EnableProperties {
    }
}
