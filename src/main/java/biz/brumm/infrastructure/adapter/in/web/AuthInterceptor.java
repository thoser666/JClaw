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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Interceptor zur API-Token-Authentifizierung (P2-06, Issue #65).
 * Prueft den Authorization-Header gegen gespeicherte API-Token, schuetzt die
 * Token-Verwaltung mit der System-Rolle und erlaubt Bootstrap nur ueber Loopback
 * oder ein konfiguriertes Bootstrap-Geheimnis.
 */
public class AuthInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AuthInterceptor.class);
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String AUTH_PREFIX = "/api/v1/auth";
    private static final String MCP_CONSENT_PREFIX = "/api/v1/mcp/consent";
    private static final String GENERIC_UNAUTHORIZED = "Authentifizierung erforderlich.";
    private static final String GENERIC_FORBIDDEN = "Unzureichende Berechtigung.";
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
        if (isPublicPath(path)) {
            return true;
        }
        if (isBootstrapCandidate(request, path)) {
            return handleBootstrap(request, response, path);
        }

        String token = bearerToken(request);
        if (token == null) {
            auditAuthFailure(request, path, "missing_or_invalid_header");
            sendUnauthorized(response);
            return false;
        }
        if (!authService.isValidToken(token)) {
            auditAuthFailure(request, path, "invalid_token");
            sendUnauthorized(response);
            return false;
        }
        ApiKey key = null;
        try {
            key = authService.findApiKeyByToken(token).orElse(null);
        } catch (RuntimeException _) {
            log.debug("Authentifizierter Akteur nicht ermittelbar.");
        }
        if (requiresSystemRole(path)
                && (key == null || !ApiKey.SYSTEM_ROLE.equals(key.role()))) {
            auditAuthFailure(request, path, "insufficient_role");
            sendForbidden(response);
            return false;
        }
        if (key != null) {
            request.setAttribute(ACTOR_ATTRIBUTE, "token:" + key.id());
        }
        return true;
    }

    private boolean isBootstrapCandidate(HttpServletRequest request, String path) {
        if (!"POST".equalsIgnoreCase(request.getMethod()) || !"/api/v1/auth/tokens".equals(path)) {
            return false;
        }
        List<ApiKey> existing;
        try {
            existing = authService.listApiKeys();
        } catch (RuntimeException _) {
            return true;
        }
        return existing == null || existing.isEmpty();
    }

    private boolean handleBootstrap(HttpServletRequest request, HttpServletResponse response, String path) {
        if (isLoopbackRemote(request.getRemoteAddr()) || matchesBootstrapToken(request)) {
            request.setAttribute(ACTOR_ATTRIBUTE, "bootstrap");
            return true;
        }
        auditAuthFailure(request, path, "bootstrap_not_allowed");
        sendUnauthorized(response);
        return false;
    }

    private boolean matchesBootstrapToken(HttpServletRequest request) {
        if (!properties.hasBootstrapToken()) {
            return false;
        }
        String provided = request.getHeader("X-Bootstrap-Token");
        if (provided == null || provided.isBlank()) {
            String authHeader = request.getHeader("Authorization");
            if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
                provided = authHeader.substring(BEARER_PREFIX.length()).strip();
            }
        }
        if (provided == null || provided.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                properties.bootstrapToken().getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isLoopbackRemote(String remoteAddress) {
        if (remoteAddress == null) {
            return false;
        }
        String address = remoteAddress.strip();
        return "127.0.0.1".equals(address) || "::1".equals(address)
                || "0:0:0:0:0:0:0:1".equals(address) || "localhost".equalsIgnoreCase(address);
    }

    private void auditAuthFailure(HttpServletRequest request, String path, String reason) {
        if (auditService == null) {
            return;
        }
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("method", request.getMethod());
        metadata.put("path", path);
        metadata.put("remote", String.valueOf(request.getRemoteAddr()));
        metadata.put("reason", reason);
        auditService.recordBestEffort(AuditEventTypes.AUTH_FAILED, AuditOutcome.BLOCKED,
                AuditService.ANONYMOUS_ACTOR, null, path, metadata);
    }

    private boolean isPublicPath(String path) {
        if (requiresSystemRole(path)) {
            return false;
        }
        if (path.startsWith("/css/") || path.startsWith("/js/") || path.equals("/") || path.equals("/index.html")) {
            return true;
        }
        return properties.matchesPublicPath(path);
    }

    private static boolean requiresSystemRole(String path) {
        return isPathOrChild(path, AUTH_PREFIX) || isPathOrChild(path, MCP_CONSENT_PREFIX);
    }

    private static boolean isPathOrChild(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private static String bearerToken(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String token = authHeader.substring(BEARER_PREFIX.length()).strip();
        return token.isEmpty() ? null : token;
    }

    private void sendUnauthorized(HttpServletResponse response) {
        try {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setHeader("WWW-Authenticate", "Bearer");
            response.setContentType("application/json");
            response.getWriter().write("{\"error\": \"" + GENERIC_UNAUTHORIZED + "\"}");
        } catch (Exception e) {
            log.error("Fehler beim Senden der 401-Antwort: {}", e.getMessage());
        }
    }

    private void sendForbidden(HttpServletResponse response) {
        try {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\": \"" + GENERIC_FORBIDDEN + "\"}");
        } catch (Exception e) {
            log.error("Fehler beim Senden der 403-Antwort: {}", e.getMessage());
        }
    }
}
