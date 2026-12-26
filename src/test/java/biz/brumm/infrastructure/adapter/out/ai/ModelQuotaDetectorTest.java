package biz.brumm.infrastructure.adapter.out.ai;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ModelQuotaDetectorTest {

    @Test
    void detectsQuotaIn429And402Responses() {
        assertThat(ModelQuotaDetector.isQuotaResponse(429,
                "{\"error\":{\"type\":\"insufficient_quota\"}}")).isTrue();
        assertThat(ModelQuotaDetector.isQuotaResponse(402, "")).isTrue();
        assertThat(ModelQuotaDetector.isQuotaResponse(429,
                "You exceeded your current quota")).isTrue();
        assertThat(ModelQuotaDetector.isQuotaResponse(403,
                "billing not active")).isTrue();
    }

    @Test
    void treatsRateLimitWithoutQuotaAsTransient() {
        assertThat(ModelQuotaDetector.isQuotaResponse(429,
                "{\"error\":{\"type\":\"rate_limit_exceeded\"}}")).isFalse();
        assertThat(ModelQuotaDetector.isQuotaResponse(500, "quota")).isFalse();
        assertThat(ModelQuotaDetector.isQuotaResponse(401, "insufficient_quota")).isFalse();
    }

    @Test
    void detectsQuotaInExceptionChain() {
        Throwable nested = new RuntimeException("wrapper",
                new IllegalStateException("HTTP 429: insufficient_quota"));

        assertThat(ModelQuotaDetector.isQuotaFailure(nested)).isTrue();
        assertThat(ModelQuotaDetector.isQuotaFailure(
                new RuntimeException("Connection refused"))).isFalse();
        assertThat(ModelQuotaDetector.isQuotaFailure(
                new ModelQuotaExceededException("erschoepft"))).isTrue();
        assertThat(ModelQuotaDetector.isQuotaFailure(null)).isFalse();
    }
}
