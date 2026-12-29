package biz.brumm.domain.service;

/** Ablehnung eines eingehenden Webhooks mit HTTP-Status und generischer Meldung (Issue #64). */
public class ChannelWebhookException extends RuntimeException {

    private final int httpStatus;

    public ChannelWebhookException(int httpStatus, String message) {
        super(message);
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
