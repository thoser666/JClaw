package biz.brumm.config;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShellToolPropertiesTest {

    @Test
    void acceptsValidValues() {
        assertThatCode(() -> new ShellToolProperties(true, "./workspace", 10, 5000, List.of())).doesNotThrowAnyException();
    }

    @Test
    void acceptsDefaultsWithoutValidationError() {
        assertThatCode(() -> new ShellToolProperties(false, null, null, null, null)).doesNotThrowAnyException();
    }

    @Test
    void rejectsNonPositiveTimeout() {
        assertThatThrownBy(() -> new ShellToolProperties(true, "./workspace", 0, 5000, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timeout-seconds");
        assertThatThrownBy(() -> new ShellToolProperties(true, "./workspace", -1, 5000, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNonPositiveMaxOutputChars() {
        assertThatThrownBy(() -> new ShellToolProperties(true, "./workspace", 10, 0, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-output-chars");
    }

    @Test
    void effectiveValuesFallBackToDefaults() {
        ShellToolProperties defaults = new ShellToolProperties(false, null, null, null, null);

        assertThat(defaults.effectiveWorkdir()).isEqualTo(".");
        assertThat(defaults.effectiveTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(defaults.effectiveMaxOutputChars()).isEqualTo(10_000);
        assertThat(defaults.allowedEnvironmentVariables()).isEmpty();
    }

    @Test
    void effectiveValuesUseConfiguredValues() {
        ShellToolProperties configured = new ShellToolProperties(true, "./ws", 5, 100, List.of("PATH", "MY_TOOL_HOME"));

        assertThat(configured.effectiveWorkdir()).isEqualTo("./ws");
        assertThat(configured.effectiveTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(configured.effectiveMaxOutputChars()).isEqualTo(100);
        assertThat(configured.allowedEnvironmentVariables()).containsExactly("PATH", "MY_TOOL_HOME");
    }
}
