package biz.brumm.domain.port.out;

/**
 * SecretStore-Port (P4-14): löst ein Geheimnis (z. B. API-Key) anhand einer
 * {@code secretRef} auf. Wird von TTS-Personas referenziert.
 */
public interface SecretStore {

    /**
     * Liefert den Geheimnis-Wert zur Referenz oder {@code null}, wenn nicht
     * vorhanden.
     */
    String getSecret(String secretRef);
}