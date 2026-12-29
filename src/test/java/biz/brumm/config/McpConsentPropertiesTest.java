package biz.brumm.config;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class McpConsentPropertiesTest {

    @Test
    void defaultsRequireConsentAndAutoApproveNothing() {
        McpConsentProperties defaults = McpConsentProperties.defaults();

        assertThat(defaults.isRequired()).isTrue();
        assertThat(defaults.autoApproveServers()).isEmpty();
        assertThat(defaults.autoApproves("math")).isFalse();
    }

    @Test
    void nullValuesFallBackToSafeDefaults() {
        McpConsentProperties properties = new McpConsentProperties(null, null);

        assertThat(properties.isRequired()).isTrue();
        assertThat(properties.autoApproveServers()).isEmpty();
    }

    @Test
    void autoApproveServersAreTrimmedDeduplicatedAndIgnoreBlankEntries() {
        McpConsentProperties properties = new McpConsentProperties(true,
                Arrays.asList(" math ", null, " ", "math", "filesystem"));

        assertThat(properties.autoApproveServers()).containsExactly("math", "filesystem");
        assertThat(properties.autoApproves("math")).isTrue();
        assertThat(properties.autoApproves("filesystem")).isTrue();
        assertThat(properties.autoApproves("linter")).isFalse();
        assertThat(properties.autoApproves(null)).isFalse();
    }

    @Test
    void explicitOptOutIsPreserved() {
        McpConsentProperties properties = new McpConsentProperties(false, List.of("math"));

        assertThat(properties.isRequired()).isFalse();
        assertThat(properties.autoApproves("math")).isTrue();
    }
}
