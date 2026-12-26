package biz.brumm.config;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaintTrackingPropertiesTest {

    @Test
    void defaultsAreDenyByDefaultWithFiveMinuteTtl() {
        TaintTrackingProperties defaults = TaintTrackingProperties.defaults();

        assertThat(defaults.enabled()).isFalse();
        assertThat(defaults.approvalTtl()).isEqualTo(Duration.ofMinutes(5));
        assertThat(defaults.writeTools()).isEmpty();
    }

    @Test
    void normalisesMissingValuesAndTrimsWriteTools() {
        TaintTrackingProperties properties = new TaintTrackingProperties(
                true, null, Arrays.asList(" myWriteTool ", "", null, "anotherTool"));

        assertThat(properties.enabled()).isTrue();
        assertThat(properties.approvalTtl()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.writeTools()).containsExactly("myWriteTool", "anotherTool");
        assertThat(new TaintTrackingProperties(false, null, null).writeTools()).isEmpty();
    }

    @Test
    void rejectsNonPositiveTtl() {
        assertThatThrownBy(() -> new TaintTrackingProperties(true, Duration.ZERO, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("approval-ttl");
        assertThatThrownBy(() -> new TaintTrackingProperties(true, Duration.ofSeconds(-1), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("approval-ttl");
    }
}
