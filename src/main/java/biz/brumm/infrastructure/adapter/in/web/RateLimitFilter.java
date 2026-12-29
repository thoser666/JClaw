package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.config.RateLimitProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.service.AuditService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-Memory-Rate-Limit fuer {@code /api/**} (Issue #65).
 * <p>
 * Bei {@code jclaw.security.rate-limit.enabled=false} ist der Filter ein No-op.
 * Aktiv gilt ein allgemeines Limit pro Client und Pfadgruppe; {@code /api/v1/auth/**}
 * hat ein strengeres eigenes Limit. {@code X-Forwarded-For} wird nur von konfigurierten
 * Trusted Proxies akzeptiert. Ueberschreitungen liefern 429 mit {@code Retry-After} und
 * werden ohne Token und ohne rohe IP auditiert.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final String AUTH_PREFIX = "/api/v1/auth";
    private static final String GENERIC_RATE_LIMIT = "Zu viele Anfragen. Bitte spaeter erneut versuchen.";

    private final RateLimitProperties properties;
    private final AuditService auditService;
    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public RateLimitFilter(RateLimitProperties properties, AuditService auditService, Clock clock) {
        this.properties = properties;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!properties.enabled()) {
            filterChain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
        String group = isAuthPath(path) ? "auth" : "api";
        int limit = "auth".equals(group)
                ? properties.auth().requestsPerMinute()
                : properties.api().requestsPerMinute();
        String client = resolveClient(request);
        Instant now = clock.instant();
        long minute = Math.floorDiv(now.getEpochSecond(), 60);

        if (!tryAcquire(client + "|" + group, minute, limit)) {
            log.warn("Rate-Limit ueberschritten (Gruppe '{}', Limit {}).", group, limit);
            auditRateLimit(request, path, group, limit, client);
            sendTooMany(response, now);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private boolean tryAcquire(String key, long minute, int limit) {
        AtomicBoolean allowed = new AtomicBoolean(false);
        windows.compute(key, (ignored, current) -> {
            if (current == null || current.minute() != minute) {
                allowed.set(true);
                return new Window(minute, 1);
            }
            if (current.count() < limit) {
                allowed.set(true);
                return new Window(minute, current.count() + 1);
            }
            return current;
        });
        if (windows.size() > 10_000) {
            windows.entrySet().removeIf(entry -> entry.getValue().minute() < minute);
        }
        return allowed.get();
    }

    private String resolveClient(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (!properties.trustedProxies().isEmpty() && properties.isTrustedProxy(remote)) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                String first = forwarded.split(",", 2)[0].strip();
                if (!first.isEmpty()) {
                    return first;
                }
            }
        }
        return remote == null || remote.isBlank() ? "unknown" : remote;
    }

    private void auditRateLimit(HttpServletRequest request, String path, String group, int limit, String client) {
        if (auditService == null) {
            return;
        }
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("method", request.getMethod());
        metadata.put("path", path);
        metadata.put("group", group);
        metadata.put("limit", String.valueOf(limit));
        metadata.put("clientHash", hashClient(client));
        auditService.recordBestEffort(AuditEventTypes.RATE_LIMIT_EXCEEDED, AuditOutcome.BLOCKED,
                AuditService.ANONYMOUS_ACTOR, null, path, metadata);
    }

    private static String hashClient(String client) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(client.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException _) {
            return "unavailable";
        }
    }

    private static void sendTooMany(HttpServletResponse response, Instant now) throws IOException {
        long retryAfter = 60L - Math.floorMod(now.getEpochSecond(), 60);
        response.setStatus(429);
        response.setHeader("Retry-After", String.valueOf(retryAfter));
        response.setContentType("application/json");
        response.getWriter().write("{\"error\": \"" + GENERIC_RATE_LIMIT + "\"}");
    }

    private static boolean isAuthPath(String path) {
        return path.equals(AUTH_PREFIX) || path.startsWith(AUTH_PREFIX + "/");
    }

    private record Window(long minute, int count) {
    }
}
