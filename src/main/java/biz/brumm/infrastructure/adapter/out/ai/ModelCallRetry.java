package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.AiRetryProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.concurrent.Callable;

/**
 * Wiederholt Modell-Aufrufe, wenn der Provider kurz nicht antwortet.
 * <p>
 * Ein Ollama-Neustart oder ein einzelner Timeout soll den Agenten nicht abbrechen. Die Pause
 * waechst je Versuch ({@code backoff}, dann {@code 2 * backoff}, ...), damit ein ueberlasteter
 * Dienst Zeit bekommt. Nicht wiederholt werden Fehler, die sich nicht aendern: ungueltige
 * Anfrage, falscher Schluessel, 4xx und eine Unterbrechung des Threads.
 */
@Component
public class ModelCallRetry {

    private static final Logger log = LoggerFactory.getLogger(ModelCallRetry.class);

    /** Testbarer Ersatz fuer {@link Thread#sleep(long)}. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final int maxAttempts;
    private final Duration backoff;
    private final Sleeper sleeper;

    @Autowired
    public ModelCallRetry(AiRetryProperties properties) {
        this(properties, duration -> Thread.sleep(duration));
    }

    ModelCallRetry(AiRetryProperties properties, Sleeper sleeper) {
        this.maxAttempts = Math.max(1, properties.maxAttempts());
        this.backoff = properties.backoff();
        this.sleeper = sleeper;
    }

    /**
     * Fuehrt den Aufruf aus und wiederholt ihn bei einem voruebergehenden Fehler.
     *
     * @param description Name fuer das Log, z. B. {@code Ollama-Chat}
     * @param action      der eigentliche Aufruf
     * @return das Ergebnis des ersten erfolgreichen Versuchs
     */
    public <T> T call(String description, Callable<T> action) {
        for (int attempt = 1; ; attempt++) {
            try {
                return action.call();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ModelCallException(description + " wurde unterbrochen.", false, e);
            } catch (Exception e) {
                if (attempt >= maxAttempts || !isRetryable(e)) {
                    log.warn("{} fehlgeschlagen nach {} Versuch(en): {}", description, attempt, reason(e));
                    throw asRuntime(description, e);
                }
                Duration pause = backoff.multipliedBy(attempt);
                log.warn("{} fehlgeschlagen (Versuch {}/{}): {}. Neuer Versuch in {} ms.",
                        description, attempt, maxAttempts, reason(e), pause.toMillis());
                if (!pause(description, pause)) {
                    throw new ModelCallException(description + " wurde unterbrochen.", false, e);
                }
            }
        }
    }

    private boolean pause(String description, Duration duration) {
        try {
            sleeper.sleep(duration);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("{}: Wartezeit unterbrochen, kein weiterer Versuch.", description);
            return false;
        }
    }

    static boolean isRetryable(Exception e) {
        if (e instanceof ModelCallException modelCallException) {
            return modelCallException.retryable();
        }
        if (e instanceof InterruptedIOException) {
            return false;
        }
        if (e instanceof IllegalArgumentException) {
            return false;
        }
        // Spring AI kennzeichnet endgueltige Fehler (z. B. 4xx) mit diesem Typ.
        return !e.getClass().getName().endsWith("NonTransientAiException");
    }

    private static RuntimeException asRuntime(String description, Exception e) {
        if (e instanceof RuntimeException runtimeException) {
            return runtimeException;
        }
        return new ModelCallException(description + " fehlgeschlagen: " + reason(e), false, e);
    }

    private static String reason(Exception e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}
