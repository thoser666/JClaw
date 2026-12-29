package biz.brumm.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Warnt beim Start, wenn die Webhook-Verifikation explizit mit
 * {@code jclaw.security.webhook.verification=off} abgeschaltet wurde (Issue #64).
 */
@Component
public class WebhookVerificationStartupGuard implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(WebhookVerificationStartupGuard.class);

    private final WebhookVerificationProperties properties;

    public WebhookVerificationStartupGuard(WebhookVerificationProperties properties) {
        this.properties = properties;
    }

    @Override
    public void afterPropertiesSet() {
        if (properties.verification() == WebhookVerificationProperties.Mode.OFF) {
            log.warn("Webhook-Verifikation ist deaktiviert (jclaw.security.webhook.verification=off) "
                    + "— eingehende Channel-Nachrichten werden ohne Herkunftspruefung akzeptiert. "
                    + "Nur fuer lokale Entwicklung geeignet.");
        }
    }
}
