package biz.brumm.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Startwarnung fuer eine offene API (Issue #65).
 * <p>
 * Ist die API-Authentifizierung aus und die Anwendung nicht nur an Loopback gebunden
 * oder sind Remote-Control/Channels aktiv, wird ohne Secrets eine Warnung geloggt.
 */
@Component
public class AuthExposureStartupGuard implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(AuthExposureStartupGuard.class);

    private final AuthProperties authProperties;
    private final RemoteControlProperties remoteControlProperties;
    private final ChannelProperties channelProperties;
    private final Environment environment;

    public AuthExposureStartupGuard(AuthProperties authProperties,
                                    RemoteControlProperties remoteControlProperties,
                                    ChannelProperties channelProperties,
                                    Environment environment) {
        this.authProperties = authProperties;
        this.remoteControlProperties = remoteControlProperties;
        this.channelProperties = channelProperties;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        if (authProperties.enabled()) {
            return;
        }
        String boundAddress = environment.getProperty("server.address");
        boolean nonLocalBind = boundAddress == null || boundAddress.isBlank()
                || !isLoopbackBind(boundAddress.strip());
        boolean remoteControl = remoteControlProperties != null && remoteControlProperties.enabled();
        boolean channels = channelProperties != null && channelProperties.enabled();
        if (nonLocalBind || remoteControl || channels) {
            log.warn("REST-API ist OHNE Authentifizierung erreichbar (jclaw.auth.enabled=false; "
                    + "Bind-Adresse: {}, Remote-Control: {}, Channels: {}). "
                    + "Fuer Produktion jclaw.auth.enabled=true setzen.",
                    boundAddress == null || boundAddress.isBlank() ? "alle Interfaces" : boundAddress,
                    remoteControl, channels);
        }
    }

    private static boolean isLoopbackBind(String address) {
        String value = address.startsWith("[") && address.endsWith("]")
                ? address.substring(1, address.length() - 1)
                : address;
        return "localhost".equalsIgnoreCase(value) || "127.0.0.1".equals(value)
                || "::1".equals(value) || "0:0:0:0:0:0:0:1".equals(value)
                || value.startsWith("127.");
    }
}
