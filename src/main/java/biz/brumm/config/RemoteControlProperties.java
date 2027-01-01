package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.time.Duration;

/**
 * Konfiguration für die Fernsteuerungs-APIs (Computer Use, Browser-Relais).
 * <p>
 * Diese Endpunkte steuern Desktop bzw. Browser und sind deshalb standardmäßig
 * gesperrt (Deny-by-Default). Sie werden nur freigeschaltet, wenn
 * {@code enabled=true} gesetzt ist — und dann verlangt der
 * {@link RemoteControlStartupGuard} zusätzlich eine aktive API-Authentifizierung.
 *
 * @param enabled             Fernsteuerungs-APIs freischalten (Standard {@code false})
 * @param allowUnauthenticated Freigabe bewusst ohne Auth betreiben (nur lokale Entwicklung,
 *                             Standard {@code false}); ohne diesen Schalter startet die
 *                             Anwendung nicht, wenn {@code enabled=true} und Auth aus ist
 * @param commandLeaseTimeout Zeit, die ein abgeholter Browser-/Computer-Use-Befehl als
 *                             {@code SENT} gilt, bevor er erneut eingereiht wird
 */
@ConfigurationProperties(prefix = "jclaw.security.remote-control")
public record RemoteControlProperties(boolean enabled, boolean allowUnauthenticated,
                                      Duration commandLeaseTimeout) {

    public static final Duration DEFAULT_COMMAND_LEASE_TIMEOUT = Duration.ofSeconds(60);

    @ConstructorBinding
    public RemoteControlProperties {
        if (commandLeaseTimeout == null || commandLeaseTimeout.isZero()
                || commandLeaseTimeout.isNegative()) {
            commandLeaseTimeout = DEFAULT_COMMAND_LEASE_TIMEOUT;
        }
    }

    public RemoteControlProperties(boolean enabled, boolean allowUnauthenticated) {
        this(enabled, allowUnauthenticated, DEFAULT_COMMAND_LEASE_TIMEOUT);
    }
}
