package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.AiRetryProperties;
import biz.brumm.domain.service.RunBudgetExceededException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private final int maxAttempts;
    private final Duration backoff;

    public ModelCallRetry(AiRetryProperties properties) {
        this.maxAttempts = Math.max(1, properties.maxAttempts());
        this.backoff = properties.backoff();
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
                Duration pause = pauseBefore(attempt);
                log.warn("{} fehlgeschlagen (Versuch {}/{}): {}. Neuer Versuch in {} ms.",
                        description, attempt, maxAttempts, reason(e), pause.toMillis());
                if (!pause(description, pause)) {
                    throw new ModelCallException(description + " wurde unterbrochen.", false, e);
                }
            }
        }
    }

    /** Wartezeit vor dem naechsten Versuch; waechst linear mit der Versuchsnummer. */
    Duration pauseBefore(int attempt) {
        return backoff.multipliedBy(attempt);
    }

    static boolean isRetryable(Exception e) {
        if (e instanceof RunBudgetExceededException) {
            return false;
        }
        // Eine erschoepfte Quota aendert sich durch Wiederholen nicht; der Adapter wechselt
        // stattdessen auf ein Fallback-Modell (P4-32).
        if (ModelQuotaDetector.isQuotaFailure(e)) {
            return false;
        }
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

    private boolean pause(String description, Duration duration) {
        try {
            Thread.sleep(duration);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("{}: Wartezeit unterbrochen, kein weiterer Versuch.", description);
            return false;
        }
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
