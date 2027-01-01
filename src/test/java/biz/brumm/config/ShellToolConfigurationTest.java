package biz.brumm.config;

import biz.brumm.infrastructure.adapter.out.ai.tool.ShellTool;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class ShellToolConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(EnableProperties.class, ShellToolConfiguration.class);

    @Test
    void shellToolRegisteredWhenEnabled() {
        contextRunner
                .withPropertyValues("jclaw.agent.shelltool.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(ShellTool.class));
    }

    @Test
    void shellToolAbsentWithoutEnabledProperty() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(ShellTool.class));
    }

    @Test
    void shellToolAbsentWhenDisabled() {
        contextRunner
                .withPropertyValues("jclaw.agent.shelltool.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(ShellTool.class));
    }

    @Test
    void shellToolBindsAllowedEnvironmentVariables() {
        contextRunner
                .withPropertyValues("jclaw.agent.shelltool.enabled=true",
                        "jclaw.agent.shelltool.allowed-environment-variables=PATH,MY_TOOL_HOME")
                .run(context -> {
                    assertThat(context.getBean(ShellToolProperties.class).allowedEnvironmentVariables())
                            .containsExactly("PATH", "MY_TOOL_HOME");
                    assertThat(context).hasSingleBean(ShellTool.class);
                });
    }

    @Test
    void shellToolBindsSandboxProperties() {
        contextRunner
                .withPropertyValues("jclaw.agent.shelltool.enabled=true",
                        "jclaw.security.sandbox.enabled=true",
                        "jclaw.security.sandbox.shell.workdir-roots=.",
                        "jclaw.security.sandbox.shell.allow-commands=echo",
                        "jclaw.security.sandbox.shell.env-allowlist=PATH")
                .run(context -> {
                    SandboxProperties sandbox = context.getBean(SandboxProperties.class);
                    assertThat(sandbox.enabled()).isTrue();
                    assertThat(sandbox.shell().workdirRoots()).containsExactly(".");
                    assertThat(sandbox.shell().allowCommands()).containsExactly("echo");
                    assertThat(sandbox.shell().envAllowlist()).containsExactly("PATH");
                    assertThat(context).hasSingleBean(ShellTool.class);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({ShellToolProperties.class, SandboxProperties.class})
    static class EnableProperties {
    }
}
