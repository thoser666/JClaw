package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.TaintSource;
import biz.brumm.domain.model.TaintSourceKind;
import biz.brumm.domain.model.ToolApprovalRequest;
import biz.brumm.domain.model.ToolApprovalStatus;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.ToolApprovalException;
import biz.brumm.domain.service.ToolApprovalService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ToolApprovalRestController.class)
@Import(GlobalExceptionHandler.class)
class ToolApprovalRestControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ToolApprovalService approvalService;

    private static ToolApprovalRequest request(ToolApprovalStatus status) {
        return new ToolApprovalRequest("a1", "run-1", "runCommand", "hash-1",
                "{\"cmd\":\"echo hi\"}",
                List.of(new TaintSource(TaintSourceKind.WEB, "web_fetch", NOW, "example.com")),
                status, NOW, NOW.plusSeconds(300), null, null, null);
    }

    @Test
    void pendingListsOpenRequestsWithSources() throws Exception {
        when(approvalService.pending()).thenReturn(List.of(request(ToolApprovalStatus.PENDING)));

        mockMvc.perform(get("/api/v1/tool-approvals"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("a1"))
                .andExpect(jsonPath("$[0].runId").value("run-1"))
                .andExpect(jsonPath("$[0].toolName").value("runCommand"))
                .andExpect(jsonPath("$[0].argumentHash").value("hash-1"))
                .andExpect(jsonPath("$[0].status").value("PENDING"))
                .andExpect(jsonPath("$[0].expiresAt").value("2026-12-29T10:05:00Z"))
                .andExpect(jsonPath("$[0].taintSources[0].kind").value("WEB"))
                .andExpect(jsonPath("$[0].taintSources[0].reference").value("example.com"));
    }

    @Test
    void getReturnsRequestOrNotFound() throws Exception {
        when(approvalService.findById("a1")).thenReturn(Optional.of(request(ToolApprovalStatus.PENDING)));
        when(approvalService.findById("missing")).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/v1/tool-approvals/a1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("a1"));
        mockMvc.perform(get("/api/v1/tool-approvals/missing"))
                .andExpect(status().isNotFound());
    }

    @Test
    void approveUsesAuthenticatedActor() throws Exception {
        when(approvalService.approve("a1", "token:op")).thenReturn(request(ToolApprovalStatus.APPROVED));

        mockMvc.perform(post("/api/v1/tool-approvals/a1/approve")
                        .requestAttr(AuthInterceptor.ACTOR_ATTRIBUTE, "token:op"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        verify(approvalService).approve("a1", "token:op");
    }

    @Test
    void rejectUsesAnonymousActorWhenNoAuthenticationIsBound() throws Exception {
        when(approvalService.reject("a1", AuditService.ANONYMOUS_ACTOR))
                .thenReturn(request(ToolApprovalStatus.REJECTED));

        mockMvc.perform(post("/api/v1/tool-approvals/a1/reject"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        verify(approvalService).reject("a1", AuditService.ANONYMOUS_ACTOR);
    }

    @Test
    void approvalErrorsMapToConflictAndNotFound() throws Exception {
        when(approvalService.approve(anyString(), anyString()))
                .thenThrow(new ToolApprovalException("abgelaufen", false));
        when(approvalService.reject("missing", AuditService.ANONYMOUS_ACTOR))
                .thenThrow(new ToolApprovalException("nicht gefunden", true));

        mockMvc.perform(post("/api/v1/tool-approvals/a1/approve"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("abgelaufen"));
        mockMvc.perform(post("/api/v1/tool-approvals/missing/reject"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("nicht gefunden"));
    }
}
