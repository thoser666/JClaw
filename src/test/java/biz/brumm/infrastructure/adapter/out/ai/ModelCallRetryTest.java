package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.AiRetryProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelCallRetryTest {

    private static final AiRetryProperties PROPERTIES = new AiRetryProperties(3, Duration.ofMillis(100));

    private final List<Duration> sleeps = new ArrayList<>();

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    @Test
    void returnsTheResultOfTheFirstAttemptWithoutPausing() {
        AtomicInteger calls = new AtomicInteger();

        String result = retry().call("Test", () -> {
            calls.incrementAndGet();
            return "ok";
        });

        assertThat(result).isEqualTo("ok");
        assertThat(calls).hasValue(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void retriesATransientFailureAndGrowsThePause() {
        AtomicInteger calls = new AtomicInteger();
        Callable<String> flaky = () -> {
            if (calls.incrementAndGet() < 3) {
                throw new IllegalStateException("Connection refused");
            }
            return "ok";
        };

        String result = retry().call("Ollama-Chat", flaky);

        assertThat(result).isEqualTo("ok");
        assertThat(calls).hasValue(3);
        // 100 ms vor dem zweiten Versuch, 200 ms vor dem dritten.
        assertThat(sleeps).containsExactly(Duration.ofMillis(100), Duration.ofMillis(200));
    }

    @Test
    void givesUpAfterTheConfiguredAttemptsAndRethrowsTheOriginalError() {
        IllegalStateException failure = new IllegalStateException("Connection refused");
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry().call("Ollama-Chat", () -> {
            calls.incrementAndGet();
            throw failure;
        })).isSameAs(failure);

        assertThat(calls).hasValue(3);
        assertThat(sleeps).hasSize(2);
    }

    @Test
    void doesNotRetryAnInvalidRequest() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry().call("Ollama-Chat", () -> {
            calls.incrementAndGet();
            throw new IllegalArgumentException("Modellname fehlt");
        })).isInstanceOf(IllegalArgumentException.class);

        assertThat(calls).hasValue(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void doesNotRetryAPermanentModelError() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry().call("OpenAI-Chat", () -> {
            calls.incrementAndGet();
            throw new ModelCallException("OpenAI HTTP 401", false);
        })).isInstanceOf(ModelCallException.class);

        assertThat(calls).hasValue(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void retriesATemporaryModelError() {
        AtomicInteger calls = new AtomicInteger();

        String result = retry().call("OpenAI-Chat", () -> {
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

        assertThatThrownBy(() -> retry().call("Ollama-Chat", () -> {
            calls.incrementAndGet();
            throw new InterruptedException("abgebrochen");
        })).isInstanceOf(ModelCallException.class)
                .hasMessageContaining("unterbrochen");

        assertThat(calls).hasValue(1);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void stopsWhenThePauseItselfIsInterrupted() {
        ModelCallRetry retry = new ModelCallRetry(PROPERTIES, duration -> {
            throw new InterruptedException("abgebrochen");
        });
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> retry.call("Ollama-Chat", () -> {
            calls.incrementAndGet();
            throw new IllegalStateException("Connection refused");
        })).isInstanceOf(ModelCallException.class);

        assertThat(calls).hasValue(1);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void normalisesMissingPropertyValuesToTheDefaults() {
        AiRetryProperties defaults = new AiRetryProperties(0, null);

        assertThat(defaults.maxAttempts()).isEqualTo(AiRetryProperties.DEFAULT_MAX_ATTEMPTS);
        assertThat(defaults.backoff()).isEqualTo(AiRetryProperties.DEFAULT_BACKOFF);
    }

    private ModelCallRetry retry() {
        return new ModelCallRetry(PROPERTIES, sleeps::add);
    }
}
