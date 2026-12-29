package biz.brumm.domain.port.out;

import biz.brumm.domain.model.Channel;
import biz.brumm.domain.model.ChannelMessage;
import biz.brumm.domain.model.WebhookAuthResult;
import biz.brumm.domain.model.WebhookRequest;

/**
 * Erweiterung fuer webhook-basierte Channel-Adapter (Issue #64): prueft die Herkunft
 * einer eingehenden Anfrage und parst den verifizierten Roh-Payload.
 */
public interface WebhookChannelAdapter extends ChannelAdapter {

    WebhookAuthResult verifyInbound(Channel channel, WebhookRequest request);

    ChannelMessage inboundFromWebhook(Channel channel, String rawPayload);
}
