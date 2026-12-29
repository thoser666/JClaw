package biz.brumm.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

@ExtendWith(OutputCaptureExtension.class)
class McpConsentStartupGuardTest {

    @Test
    void requiredModeStartsWithoutWarning(CapturedOutput output) {
        McpConsentStartupGuard guard = new McpConsentStartupGuard(McpConsentProperties.defaults());

        assertThatCode(guard::afterPropertiesSet).doesNotThrowAnyException();
        assertThat(output.getOut()).doesNotContain("MCP-Consent ist deaktiviert");
    }

    @Test
    void optOutLogsExplicitWarning(CapturedOutput output) {
        McpConsentStartupGuard guard = new McpConsentStartupGuard(new McpConsentProperties(false, List.of()));

        assertThatCode(guard::afterPropertiesSet).doesNotThrowAnyException();
        assertThat(output.getOut()).contains("MCP-Consent ist deaktiviert");
        assertThat(output.getOut()).contains("ohne explizite Betreiber-Freigabe");
    }
}
