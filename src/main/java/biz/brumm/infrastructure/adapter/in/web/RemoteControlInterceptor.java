package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.config.RemoteControlProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Zugriffs-Gate und Audit-Log für die Fernsteuerungs-APIs (Computer Use, Browser-Relais).
 * <p>
 * Solange {@code jclaw.security.remote-control.enabled} nicht gesetzt ist, antworten
 * diese Endpunkte mit 403 (Deny-by-Default). Jeder erlaubte Zugriff wird mit Methode,
 * Pfad, Client-Adresse und Auth-Status protokolliert, damit Desktop-/Browser-Steuerung
 * nachvollziehbar bleibt.
 */
public class RemoteControlInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(RemoteControlInterceptor.class);

    private final RemoteControlProperties properties;
    private final boolean authEnabled;

    public RemoteControlInterceptor(RemoteControlProperties properties, boolean authEnabled) {
        this.properties = properties;
        this.authEnabled = authEnabled;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String method = request.getMethod();
        String path = request.getRequestURI();
        String remote = request.getRemoteAddr();

        if (!properties.enabled()) {
            log.warn("Remote-Control-Zugriff blockiert (Feature aus): {} {} von {}", method, path, remote);
            sendForbidden(response,
                    "Remote-Control ist deaktiviert (jclaw.security.remote-control.enabled=true).");
            return false;
        }

        log.info("Remote-Control-Audit: {} {} von {} (Authentifizierung: {})",
                method, path, remote, authEnabled ? "aktiv" : "AUS");
        return true;
    }

    private void sendForbidden(HttpServletResponse response, String message) {
        try {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\": \"" + message + "\"}");
        } catch (Exception e) {
            log.error("Fehler beim Senden der 403-Antwort: {}", e.getMessage());
        }
    }
}
