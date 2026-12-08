package biz.brumm.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Fail-closed Startprüfung für die Fernsteuerungs-APIs (P4-11/P4-12).
 * <p>
 * Sind Computer Use bzw. Browser-Relais aktiviert, dürfen sie nur mit aktiver
 * API-Authentifizierung laufen. Andernfalls bricht der Start ab — statt eine
 * Desktop-/Browser-Steuerung ohne jede Zugangskontrolle zu exponieren.
 * Für lokale Entwicklung lässt sich das bewusst über
 * {@code jclaw.security.remote-control.allow-unauthenticated=true} aufheben.
 */
@Component
public class RemoteControlStartupGuard implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(RemoteControlStartupGuard.class);

    private final RemoteControlProperties properties;
    private final Environment environment;

    public RemoteControlStartupGuard(RemoteControlProperties properties, Environment environment) {
        this.properties = properties;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        if (!properties.enabled()) {
            log.debug("Remote-Control-APIs sind deaktiviert (Deny-by-Default).");
            return;
        }
        boolean authEnabled = environment.getProperty("jclaw.auth.enabled", Boolean.class, false);
        if (!authEnabled && !properties.allowUnauthenticated()) {
            throw new IllegalStateException(
                    "jclaw.security.remote-control.enabled=true erfordert Authentifizierung: "
                            + "jclaw.auth.enabled=true setzen (oder für lokale Entwicklung bewusst "
                            + "jclaw.security.remote-control.allow-unauthenticated=true).");
        }
        if (!authEnabled) {
            log.warn("Remote-Control-APIs sind OHNE Authentifizierung aktiv "
                    + "(jclaw.security.remote-control.allow-unauthenticated=true) — nur für lokale Entwicklung.");
        }
    }
}
