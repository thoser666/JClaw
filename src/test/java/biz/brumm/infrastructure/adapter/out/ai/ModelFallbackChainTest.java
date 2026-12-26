package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.AiFallbackProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelFallbackChainTest {

    @Test
    void ordersPrimaryBeforeDeduplicatedFallbacks() {
        AiFallbackProperties properties = new AiFallbackProperties(
                List.of("backup", "primary", " backup "));

        ModelFallbackChain chain = ModelFallbackChain.create(" primary ", properties);

        assertThat(chain.current()).isEqualTo("primary");
        assertThat(chain.hasNext()).isTrue();
        assertThat(chain.next()).isEqualTo("backup");
        assertThat(chain.hasNext()).isFalse();
    }

    @Test
    void rejectsNextWhenNoFallbackIsConfigured() {
        ModelFallbackChain chain = ModelFallbackChain.create("primary", AiFallbackProperties.defaults());

        assertThat(chain.hasNext()).isFalse();
        assertThatThrownBy(chain::next)
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void keepsBlankPrimaryWhenNoFallbackIsConfigured() {
        ModelFallbackChain chain = ModelFallbackChain.create(null, null);

        assertThat(chain.current()).isEmpty();
        assertThat(chain.hasNext()).isFalse();
    }
}
