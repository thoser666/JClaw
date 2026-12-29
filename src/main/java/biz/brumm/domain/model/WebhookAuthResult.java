package biz.brumm.domain.model;

/**
 * Ergebnis der Webhook-Authentifizierung eines Channel-Adapters (Issue #64).
 *
 * @param verified   {@code true}, wenn Token oder Signatur gueltig sind
 * @param httpStatus HTTP-Status fuer eine Ablehnung (401/403)
 * @param reason     Kurzer, geheimnisfreier Ablehnungsgrund fuer Audit/Log
 */
public record WebhookAuthResult(boolean verified, int httpStatus, String reason) {

    public static WebhookAuthResult ok() {
        return new WebhookAuthResult(true, 200, "ok");
    }

    public static WebhookAuthResult rejected(int httpStatus, String reason) {
        return new WebhookAuthResult(false, httpStatus, reason);
    }
}
