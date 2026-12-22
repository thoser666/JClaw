package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.config.AuthProperties;
import biz.brumm.domain.model.ApiKey;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.service.AuthService;
import biz.brumm.domain.service.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Interceptor zur API-Token-Authentifizierung.
 * Prüft den Authorization-Header gegen gespeicherte API-Token.
 */
public class AuthInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AuthInterceptor.class);
    private static final String BEARER_PREFIX = "Bearer ";
    /** Request-Attribut mit dem authentifizierten Akteur ({@code token:<id>}). */
    public static final String ACTOR_ATTRIBUTE = "jclaw.auth.actor";

    private final AuthService authService;
    private final AuthProperties properties;
    private final AuditService auditService;

    public AuthInterceptor(AuthService authService, AuthProperties properties) {
        this(authService, properties, null);
    }

    public AuthInterceptor(AuthService authService, AuthProperties properties, AuditService auditService) {
        this.authService = authService;
        this.properties = properties;
        this.auditService = auditService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!properties.enabled()) {
            return true;
        }

        String path = request.getRequestURI();

        // Öffentliche Pfade überspringen
        if (isPublicPath(path)) {
            return true;
        }

        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            auditAuthFailure(request, path, "missing_or_invalid_header");
            sendUnauthorized(response, "Authorization-Header fehlt oder ungültig.");
            return false;
        }

        String token = authHeader.substring(BEARER_PREFIX.length());
        if (!authService.isValidToken(token)) {
            auditAuthFailure(request, path, "invalid_token");
            sendUnauthorized(response, "Ungültiger API-Token.");
            return false;
        }

        if (auditService != null) {
            try {
                ApiKey key = authService.findApiKeyByToken(token).orElse(null);
                if (key != null) {
                    request.setAttribute(ACTOR_ATTRIBUTE, "token:" + key.id());
                }
            } catch (RuntimeException e) {
                log.debug("Authentifizierter Akteur nicht ermittelbar: {}", e.getMessage());
            }
        }
        return true;
    }

    private void auditAuthFailure(HttpServletRequest request, String path, String reason) {
        if (auditService == null) {
            return;
        }
        java.util.Map<String, String> metadata = new java.util.LinkedHashMap<>();
        metadata.put("method", request.getMethod());
        metadata.put("path", path);
        metadata.put("remote", String.valueOf(request.getRemoteAddr()));
        metadata.put("reason", reason);
        auditService.recordBestEffort(AuditEventTypes.AUTH_FAILED, AuditOutcome.BLOCKED,
                AuditService.ANONYMOUS_ACTOR, null, path, metadata);
    }

    private boolean isPublicPath(String path) {
        if (path.startsWith("/css/") || path.startsWith("/js/") || path.equals("/") || path.equals("/index.html")) {
            return true;
        }
        return properties.publicPaths().stream().anyMatch(path::startsWith);
    }

    private void sendUnauthorized(HttpServletResponse response, String message) {
        try {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\": \"" + message + "\"}");
        } catch (Exception e) {
            log.error("Fehler beim Senden der 401-Antwort: {}", e.getMessage());
        }
    }
}
