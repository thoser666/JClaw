package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.config.AuthProperties;
import biz.brumm.domain.model.ApiKey;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class AuthInterceptorTest {

    private AuthService authService;
    private AuditService auditService;
    private AuthInterceptor interceptor;

    @BeforeEach
    void setUp() {
        authService = mock(AuthService.class);
        auditService = mock(AuditService.class);
        AuthProperties properties = new AuthProperties(true, Set.of("/api/v1/gateway/status"));
        interceptor = new AuthInterceptor(authService, properties, auditService);
    }

    @Test
    void allowsRequestWhenAuthDisabled() {
        AuthProperties disabledProps = AuthProperties.disabled();
        AuthInterceptor disabledInterceptor = new AuthInterceptor(authService, disabledProps);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/tasks");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(disabledInterceptor.preHandle(request, response, null)).isTrue();
    }

    @Test
    void allowsPublicPaths() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/gateway/status");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isTrue();
    }

    @Test
    void publicPathMatchesSegmentsButNotSimilarPrefix() {
        MockHttpServletRequest child = new MockHttpServletRequest("GET", "/api/v1/gateway/status/child");
        MockHttpServletRequest similar = new MockHttpServletRequest("GET", "/api/v1/gateway/status-aehnlich");

        assertThat(interceptor.preHandle(child, new MockHttpServletResponse(), null)).isTrue();
        assertThat(interceptor.preHandle(similar, new MockHttpServletResponse(), null)).isFalse();
    }

    @Test
    void allowsStaticResources() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/css/app.css");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isTrue();
    }

    @Test
    void rejectsRequestWithoutAuthorizationHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/tasks");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
        assertThat(response.getContentAsString()).contains("Authentifizierung erforderlich.");
    }

    @Test
    void rejectsRequestWithInvalidToken() throws Exception {
        when(authService.isValidToken("invalid")).thenReturn(false);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/tasks");
        request.addHeader("Authorization", "Bearer invalid");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
        assertThat(response.getContentAsString()).doesNotContain("invalid");
    }

    @Test
    void allowsRequestWithValidToken() {
        when(authService.isValidToken("valid-token")).thenReturn(true);
        when(authService.findApiKeyByToken("valid-token")).thenReturn(Optional.of(
                new ApiKey("id-1", "bot", "hash", Instant.now(), "system")));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/tasks");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isTrue();
        assertThat(request.getAttribute(AuthInterceptor.ACTOR_ATTRIBUTE)).isEqualTo("token:id-1");
    }

    @Test
    void rejectsRequestWithWrongAuthScheme() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/tasks");
        request.addHeader("Authorization", "Basic dXNlcjpwYXNz");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isFalse();
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
    }

    @Test
    void authEndpointsRequireTokenWhenEnabled() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/tokens");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
        verify(auditService).recordBestEffort(eq(AuditEventTypes.AUTH_FAILED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.ANONYMOUS_ACTOR), isNull(), eq("/api/v1/auth/tokens"), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void authEndpointsRejectNonSystemRoleWith403AndAudit() {
        when(authService.isValidToken("user-token")).thenReturn(true);
        when(authService.findApiKeyByToken("user-token")).thenReturn(Optional.of(
                new ApiKey("id-2", "bot", "hash", Instant.now(), "restricted")));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/tokens");
        request.addHeader("Authorization", "Bearer user-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeader("WWW-Authenticate")).isNull();
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(auditService).recordBestEffort(eq(AuditEventTypes.AUTH_FAILED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.ANONYMOUS_ACTOR), isNull(), eq("/api/v1/auth/tokens"), metadata.capture());
        assertThat(metadata.getValue()).containsEntry("reason", "insufficient_role");
        assertThat(metadata.getValue().values()).noneMatch(value -> value.contains("user-token"));
    }

    @Test
    void authEndpointsAllowSystemRole() {
        when(authService.isValidToken("system-token")).thenReturn(true);
        when(authService.findApiKeyByToken("system-token")).thenReturn(Optional.of(
                new ApiKey("id-3", "admin", "hash", Instant.now(), ApiKey.SYSTEM_ROLE)));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/tokens");
        request.addHeader("Authorization", "Bearer system-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isTrue();
        assertThat(request.getAttribute(AuthInterceptor.ACTOR_ATTRIBUTE)).isEqualTo("token:id-3");
    }

    @Test
    void consentEndpointsRequireTokenWhenEnabled() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/mcp/consent");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
        verify(auditService).recordBestEffort(eq(AuditEventTypes.AUTH_FAILED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.ANONYMOUS_ACTOR), isNull(), eq("/api/v1/mcp/consent"), any());
    }

    @Test
    void consentEndpointsRejectNonSystemRoleWith403AndAudit() throws Exception {
        when(authService.isValidToken("user-token")).thenReturn(true);
        when(authService.findApiKeyByToken("user-token")).thenReturn(Optional.of(
                new ApiKey("id-4", "bot", "hash", Instant.now(), "restricted")));

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/mcp/consent/servers/math");
        request.addHeader("Authorization", "Bearer user-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(auditService).recordBestEffort(eq(AuditEventTypes.AUTH_FAILED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.ANONYMOUS_ACTOR), isNull(), eq("/api/v1/mcp/consent/servers/math"), metadata.capture());
        assertThat(metadata.getValue()).containsEntry("reason", "insufficient_role");
    }

    @Test
    void consentEndpointsAllowSystemRoleAndSimilarPrefixStaysRegularApi() {
        when(authService.isValidToken("system-token")).thenReturn(true);
        when(authService.findApiKeyByToken("system-token")).thenReturn(Optional.of(
                new ApiKey("id-5", "admin", "hash", Instant.now(), ApiKey.SYSTEM_ROLE)));
        MockHttpServletRequest consent = new MockHttpServletRequest("POST", "/api/v1/mcp/consent/tools/math_add");
        consent.addHeader("Authorization", "Bearer system-token");

        assertThat(interceptor.preHandle(consent, new MockHttpServletResponse(), null)).isTrue();
        assertThat(consent.getAttribute(AuthInterceptor.ACTOR_ATTRIBUTE)).isEqualTo("token:id-5");

        when(authService.isValidToken("user-token")).thenReturn(true);
        when(authService.findApiKeyByToken("user-token")).thenReturn(Optional.of(
                new ApiKey("id-6", "bot", "hash", Instant.now(), "restricted")));
        MockHttpServletRequest similar = new MockHttpServletRequest("GET", "/api/v1/mcp/consent-aehnlich");
        similar.addHeader("Authorization", "Bearer user-token");

        assertThat(interceptor.preHandle(similar, new MockHttpServletResponse(), null)).isTrue();
    }

    @Test
    void allowsBootstrapFromLoopbackWhenNoTokensExist() {
        when(authService.listApiKeys()).thenReturn(List.of());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/tokens");
        request.setRemoteAddr("127.0.0.1");

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), null)).isTrue();
        assertThat(request.getAttribute(AuthInterceptor.ACTOR_ATTRIBUTE)).isEqualTo("bootstrap");
    }

    @Test
    void allowsBootstrapFromIpv6LoopbackWhenNoTokensExist() {
        when(authService.listApiKeys()).thenReturn(List.of());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/tokens");
        request.setRemoteAddr("::1");

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), null)).isTrue();
    }

    @Test
    void rejectsRemoteBootstrapWithoutSecret() {
        when(authService.listApiKeys()).thenReturn(List.of());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/tokens");
        request.setRemoteAddr("203.0.113.5");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
        verify(auditService).recordBestEffort(eq(AuditEventTypes.AUTH_FAILED), eq(AuditOutcome.BLOCKED),
                eq(AuditService.ANONYMOUS_ACTOR), isNull(), eq("/api/v1/auth/tokens"), any());
    }

    @Test
    void allowsRemoteBootstrapWithConfiguredSecret() {
        when(authService.listApiKeys()).thenReturn(List.of());
        AuthInterceptor guarded = new AuthInterceptor(authService,
                new AuthProperties(true, Set.of(), "bootstrap-secret"), auditService);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/tokens");
        request.setRemoteAddr("203.0.113.5");
        request.addHeader("X-Bootstrap-Token", "bootstrap-secret");

        assertThat(guarded.preHandle(request, new MockHttpServletResponse(), null)).isTrue();
    }

    @Test
    void allowsRemoteBootstrapWithBearerSecret() {
        when(authService.listApiKeys()).thenReturn(List.of());
        AuthInterceptor guarded = new AuthInterceptor(authService,
                new AuthProperties(true, Set.of(), "bootstrap-secret"), auditService);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/tokens");
        request.setRemoteAddr("203.0.113.5");
        request.addHeader("Authorization", "Bearer bootstrap-secret");

        assertThat(guarded.preHandle(request, new MockHttpServletResponse(), null)).isTrue();
    }

    @Test
    void rejectsRemoteBootstrapWithWrongSecret() {
        when(authService.listApiKeys()).thenReturn(List.of());
        AuthInterceptor guarded = new AuthInterceptor(authService,
                new AuthProperties(true, Set.of(), "bootstrap-secret"), auditService);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/tokens");
        request.setRemoteAddr("203.0.113.5");
        request.addHeader("X-Bootstrap-Token", "wrong");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(guarded.preHandle(request, response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
    }

    @Test
    void bootstrapIsRejectedOnceTokensExist() {
        when(authService.listApiKeys()).thenReturn(List.of(
                new ApiKey("id-1", "existing", "hash", Instant.now(), ApiKey.SYSTEM_ROLE)));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/tokens");
        request.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, null)).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
    }
}
