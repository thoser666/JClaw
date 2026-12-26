package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.AiRetryProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelCallRetryTest {

    private static final AiRetryProperties PROPERTIES = new AiRetryProperties(3, Duration.ofMillis(100));

    private final ModelCallRetry retry = new ModelCallRetry(PROPERTIES);

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    @Test
    void returnsTheResultOfTheFirstAttempt() {
        AtomicInteger calls = new AtomicInteger();

        String result = retry.call("Test", () -> {
            calls.incrementAndGet();
            return "ok";
        });

        assertThat(result).isEqualTo("ok");
        assertThat(calls).hasValue(1);
    }

    @Test
    void retriesATransientFailureUntilItSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        Callable<String> flaky = () -> {
            if (calls.incrementAndGet() < 3) {
                throw new IllegalStateException("Connection refused");
            }
            return "ok";
        };

        assertThat(retry.call("Ollama-Chat", flaky)).isEqualTo("ok");
        assertThat(calls).hasValue(3);
    }

    @Test
    void growsThePauseWithEachAttempt() {
        assertThat(retry.pauseBefore(1)).isEqualTo(Duration.ofMillis(100));
        assertThat(retry.pauseBefore(2)).isEqualTo(Duration.ofMillis(200));
        assertThat(retry.pauseBefore(3)).isEqualTo(Duration.ofMillis(300));
    }

    @Test
    void givesUpAfterTheConfiguredAttemptsAndRethrowsTheOriginalError() {
        IllegalStateException failure = new IllegalStateException("Connection refused");
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry.call("Ollama-Chat", () -> {
            calls.incrementAndGet();
            throw failure;
        })).isSameAs(failure);

        assertThat(calls).hasValue(3);
    }

    @Test
    void doesNotRetryAnInvalidRequest() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry.call("Ollama-Chat", () -> {
            calls.incrementAndGet();
            throw new IllegalArgumentException("Modellname fehlt");
        })).isInstanceOf(IllegalArgumentException.class);

        assertThat(calls).hasValue(1);
    }

    @Test
    void doesNotRetryAPermanentModelError() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry.call("OpenAI-Chat", () -> {
            calls.incrementAndGet();
            throw new ModelCallException("OpenAI HTTP 401", false);
        })).isInstanceOf(ModelCallException.class);

        assertThat(calls).hasValue(1);
    }

    @Test
    void doesNotRetryAQuotaError() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry.call("OpenAI-Chat", () -> {
            calls.incrementAndGet();
            throw new ModelCallException("OpenAI HTTP 429: insufficient_quota", true);
        })).isInstanceOf(ModelCallException.class);

        assertThat(calls).hasValue(1);
    }

    @Test
    void retriesATemporaryModelError() {
        AtomicInteger calls = new AtomicInteger();

        String result = retry.call("OpenAI-Chat", () -> {
            if (calls.incrementAndGet() == 1) {
                throw new ModelCallException("OpenAI HTTP 503", true);
            }
            return "ok";
        });

        assertThat(result).isEqualTo("ok");
        assertThat(calls).hasValue(2);
    }

    @Test
    void stopsAtAnInterruptedCallAndKeepsTheInterruptFlag() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry.call("Ollama-Chat", () -> {
            calls.incrementAndGet();
            throw new InterruptedException("abgebrochen");
        })).isInstanceOf(ModelCallException.class)
                .hasMessageContaining("unterbrochen");

        assertThat(calls).hasValue(1);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void stopsWhenTheThreadIsInterruptedDuringThePause() {
        Thread.currentThread().interrupt();
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry.call("Ollama-Chat", () -> {
            calls.incrementAndGet();
            throw new IllegalStateException("Connection refused");
        })).isInstanceOf(ModelCallException.class)
                .hasMessageContaining("unterbrochen");

        assertThat(calls).hasValue(1);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void normalisesMissingPropertyValuesToTheDefaults() {
        AiRetryProperties defaults = new AiRetryProperties(0, null);

        assertThat(defaults.maxAttempts()).isEqualTo(AiRetryProperties.DEFAULT_MAX_ATTEMPTS);
        assertThat(defaults.backoff()).isEqualTo(AiRetryProperties.DEFAULT_BACKOFF);
    }
}
