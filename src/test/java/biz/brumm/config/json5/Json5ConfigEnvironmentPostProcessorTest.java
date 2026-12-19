package biz.brumm.config.json5;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.bootstrap.DefaultBootstrapContext;
import org.springframework.boot.logging.DeferredLogs;
import org.springframework.boot.support.EnvironmentPostProcessorsFactory;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class Json5ConfigEnvironmentPostProcessorTest {

    @TempDir
    Path tempDir;

    @Test
    void isRegisteredInSpringFactories() {
        List<EnvironmentPostProcessor> processors = EnvironmentPostProcessorsFactory
                .fromSpringFactories(getClass().getClassLoader())
                .getEnvironmentPostProcessors(new DeferredLogs(), new DefaultBootstrapContext());

        assertThat(processors).anyMatch(Json5ConfigEnvironmentPostProcessor.class::isInstance);
    }

    @Test
    void loadsJson5ConfigIntoEnvironment() throws IOException {
        Files.writeString(tempDir.resolve("openclaw.json"), """
                {
                  "agents": {
                    "max-iterations": 8
                  }
                }
                """);
        MockEnvironment environment = new MockEnvironment()
                .withProperty("jclaw.config.dir", tempDir.toString());

        new Json5ConfigEnvironmentPostProcessor().postProcessEnvironment(environment, null);

        assertThat(environment.getPropertySources())
                .anyMatch(source -> Json5ConfigEnvironmentPostProcessor.PROPERTY_SOURCE_NAME.equals(source.getName()));
        assertThat(environment.getProperty("jclaw.agent.max-iterations")).isEqualTo("8");
    }
}
