package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.config.RemoteControlProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.AuditWriteException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class RemoteControlAuditTest {

    @Test
    void disabledAccessIsAuditedAsBlocked() throws Exception {
        AuditService auditService = mock(AuditService.class);
        RemoteControlInterceptor interceptor = new RemoteControlInterceptor(
                new RemoteControlProperties(false, false), true, auditService);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/browser/relays");
        request.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, new Object());

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        verify(auditService).recordBestEffort(eq(AuditEventTypes.REMOTE_CONTROL_ACCESS),
                eq(AuditOutcome.BLOCKED), eq("anonymous"), any(), eq("/api/v1/browser/relays"), any());
    }

    @Test
    void allowedAccessUsesAuthenticatedActor() throws Exception {
        AuditService auditService = mock(AuditService.class);
        RemoteControlInterceptor interceptor = new RemoteControlInterceptor(
                new RemoteControlProperties(true, false), true, auditService);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/computer-use/sessions");
        request.setRemoteAddr("127.0.0.1");
        request.setAttribute(AuthInterceptor.ACTOR_ATTRIBUTE, "token:abc");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, new Object());

        assertThat(allowed).isTrue();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(auditService).record(eq(AuditEventTypes.REMOTE_CONTROL_ACCESS), eq(AuditOutcome.ALLOWED),
                eq("token:abc"), org.mockito.ArgumentMatchers.isNull(), eq("/api/v1/computer-use/sessions"),
                metadata.capture());
        assertThat(metadata.getValue())
                .containsEntry("method", "POST")
                .containsEntry("remote", "127.0.0.1");
    }

    @Test
    void auditWriteFailureBlocksRemoteControlFailClosed() throws Exception {
        AuditService auditService = mock(AuditService.class);
        doThrow(new AuditWriteException("db kaputt", new RuntimeException()))
                .when(auditService).record(any(), any(), any(), any(), any(), any());
        RemoteControlInterceptor interceptor = new RemoteControlInterceptor(
                new RemoteControlProperties(true, false), true, auditService);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/browser/relays");
        request.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, new Object());

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("fail-closed");
        verify(auditService, never()).recordBestEffort(any(), any(), any(), any(), any(), any());
    }
}
