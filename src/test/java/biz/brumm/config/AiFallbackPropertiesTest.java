package biz.brumm.config;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class AiFallbackPropertiesTest {

    @Test
    void normalisesMissingAndBlankModels() {
        AiFallbackProperties missing = new AiFallbackProperties(null);
        AiFallbackProperties normalized = new AiFallbackProperties(
                Arrays.asList(" gpt-fallback ", "", null, "gpt-second"));

        assertThat(missing.models()).isEmpty();
        assertThat(AiFallbackProperties.defaults().models()).isEmpty();
        assertThat(normalized.models()).containsExactly("gpt-fallback", "gpt-second");
    }
}
