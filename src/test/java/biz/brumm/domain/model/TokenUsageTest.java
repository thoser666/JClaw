package biz.brumm.domain.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokenUsageTest {

    @Test
    void noneIsEmptyAndZero() {
        assertThat(TokenUsage.NONE.isEmpty()).isTrue();
        assertThat(TokenUsage.NONE.totalTokens()).isZero();
    }

    @Test
    void totalTokensIsPromptPlusCompletion() {
        TokenUsage usage = new TokenUsage(120, 30);

        assertThat(usage.totalTokens()).isEqualTo(150);
        assertThat(usage.isEmpty()).isFalse();
    }

    @Test
    void plusAddsBothCountersAcrossCalls() {
        TokenUsage first = new TokenUsage(100, 10);
        TokenUsage second = new TokenUsage(150, 20);

        TokenUsage sum = first.plus(second);

        assertThat(sum).isEqualTo(new TokenUsage(250, 30));
        assertThat(first.plus(null)).isEqualTo(first);
    }

    @Test
    void negativeCountersAreRejected() {
        assertThatThrownBy(() -> new TokenUsage(-1, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("negativ");
    }
}
