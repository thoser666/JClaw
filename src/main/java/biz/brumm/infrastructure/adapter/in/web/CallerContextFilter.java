package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.ApiKey;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.service.AuthService;
import biz.brumm.domain.service.CallerContextHolder;
import biz.brumm.domain.service.CallerContextService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

/**
 * Erfasst den Aufrufer-Kontext einer HTTP-Anfrage (P4-31) und bindet ihn fuer die Dauer
 * der Anfrage an den Thread. Der Kontext wird aus dem API-Token (Akteur und Rolle) oder
 * der Standardrolle gebildet. Hintergrundarbeit, Cron-Jobs und Sub-Agenten erben ihn.
 */
public class CallerContextFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final CallerContextService callerContextService;
    private final AuthService authService;

    public CallerContextFilter(CallerContextService callerContextService, AuthService authService) {
        this.callerContextService = callerContextService;
        this.authService = authService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        CallerContext context = resolve(request);
        try (var _ = CallerContextHolder.activate(context)) {
            filterChain.doFilter(request, response);
        }
    }

    private CallerContext resolve(HttpServletRequest request) {
        String token = bearerToken(request);
        if (token != null && authService != null) {
            try {
                Optional<ApiKey> key = authService.findApiKeyByToken(token);
                if (key.isPresent()) {
                    return callerContextService.resolve("token:" + key.get().id(), key.get().role());
                }
            } catch (RuntimeException e) {
                // Token nicht aufloesbar (z. B. Datenbankfehler): fail-closed statt Systemrechten.
                return CallerContext.denyAll("http");
            }
        }
        return callerContextService.resolve("http", null);
    }

    private static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String token = header.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }
}
