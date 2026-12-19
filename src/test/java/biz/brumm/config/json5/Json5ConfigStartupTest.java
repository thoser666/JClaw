package biz.brumm.config.json5;

import biz.brumm.JClawApplication;
import biz.brumm.config.ClawAgentProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class Json5ConfigStartupTest {

    @TempDir
    Path tempDir;

    @Test
    void loadsJson5ConfigDuringApplicationStartup() throws IOException {
        Files.writeString(tempDir.resolve("openclaw.json"), """
                {
                  "agents": {
                    "max-iterations": 17
                  }
                }
                """);

        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(JClawApplication.class)
                .properties(
                        "jclaw.config.dir=" + tempDir,
                        "server.port=0",
                        "spring.datasource.url=jdbc:h2:mem:json5startup;DB_CLOSE_DELAY=-1")
                .run()) {

            assertThat(context.getEnvironment().getPropertySources()
                    .contains(Json5ConfigEnvironmentPostProcessor.PROPERTY_SOURCE_NAME)).isTrue();
            assertThat(context.getEnvironment().getProperty("jclaw.agent.max-iterations")).isEqualTo("17");
            assertThat(context.getBean(ClawAgentProperties.class).maxIterations()).isEqualTo(17);
        }
    }
}
