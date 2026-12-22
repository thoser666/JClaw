package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.config.RemoteControlProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.AuditWriteException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Zugriffs-Gate und Audit-Log für die Fernsteuerungs-APIs (Computer Use, Browser-Relais).
 * <p>
 * Solange {@code jclaw.security.remote-control.enabled} nicht gesetzt ist, antworten
 * diese Endpunkte mit 403 (Deny-by-Default). Jeder erlaubte und abgelehnte Zugriff wird
 * im Audit-Ledger festgehalten. Ist das Ledger aktiviert und nicht beschreibbar, wird der
 * Zugriff fail-closed mit 503 abgelehnt.
 */
public class RemoteControlInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(RemoteControlInterceptor.class);

    private final RemoteControlProperties properties;
    private final boolean authEnabled;
    private final AuditService auditService;

    public RemoteControlInterceptor(RemoteControlProperties properties, boolean authEnabled) {
        this(properties, authEnabled, null);
    }

    public RemoteControlInterceptor(RemoteControlProperties properties, boolean authEnabled,
                                    AuditService auditService) {
        this.properties = properties;
        this.authEnabled = authEnabled;
        this.auditService = auditService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String method = request.getMethod();
        String path = request.getRequestURI();
        String remote = request.getRemoteAddr();
        String actor = actorOf(request);
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("method", method);
        metadata.put("path", path);
        metadata.put("remote", String.valueOf(remote));
        metadata.put("authEnabled", String.valueOf(authEnabled));

        if (!properties.enabled()) {
            log.warn("Remote-Control-Zugriff blockiert (Feature aus): {} {} von {}", method, path, remote);
            if (auditService != null) {
                metadata.put("reason", "disabled");
                auditService.recordBestEffort(AuditEventTypes.REMOTE_CONTROL_ACCESS, AuditOutcome.BLOCKED,
                        actor, null, path, metadata);
            }
            sendForbidden(response,
                    "Remote-Control ist deaktiviert (jclaw.security.remote-control.enabled=true).");
            return false;
        }

        if (auditService != null) {
            try {
                auditService.record(AuditEventTypes.REMOTE_CONTROL_ACCESS, AuditOutcome.ALLOWED,
                        actor, null, path, metadata);
            } catch (AuditWriteException e) {
                log.error("Remote-Control-Zugriff ohne Audit nicht erlaubt (fail-closed): {}", e.getMessage());
                sendServiceUnavailable(response,
                        "Audit-Ledger nicht beschreibbar; Remote-Control-Zugriff abgelehnt (fail-closed).");
                return false;
            }
        }
        log.info("Remote-Control-Audit: {} {} von {} (Authentifizierung: {})",
                method, path, remote, authEnabled ? "aktiv" : "AUS");
        return true;
    }

    private static String actorOf(HttpServletRequest request) {
        Object actor = request.getAttribute(AuthInterceptor.ACTOR_ATTRIBUTE);
        if (actor instanceof String value && !value.isBlank()) {
            return value;
        }
        return AuditService.ANONYMOUS_ACTOR;
    }

    private void sendForbidden(HttpServletResponse response, String message) {
        sendError(response, HttpServletResponse.SC_FORBIDDEN, message);
    }

    private void sendServiceUnavailable(HttpServletResponse response, String message) {
        sendError(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, message);
    }

    private void sendError(HttpServletResponse response, int status, String message) {
        try {
            response.setStatus(status);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\": \"" + message + "\"}");
        } catch (Exception e) {
            log.error("Fehler beim Senden der {}-Antwort: {}", status, e.getMessage());
        }
    }
}
