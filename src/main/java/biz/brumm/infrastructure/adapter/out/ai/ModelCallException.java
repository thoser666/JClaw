package biz.brumm.infrastructure.adapter.out.ai;

/**
 * Fehler eines Modell-Aufrufs mit der Angabe, ob ein neuer Versuch sinnvoll ist.
 * <p>
 * {@code retryable = false} gilt fuer Fehler, die sich durch Wiederholen nicht loesen:
 * ungueltige Anfrage, falscher Schluessel (4xx) oder ein erschoepftes Test-Skript.
 */
public class ModelCallException extends RuntimeException {

    private final boolean retryable;

    public ModelCallException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    public ModelCallException(String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}
