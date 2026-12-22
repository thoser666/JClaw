package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.AuditEvent;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.AuditPage;
import biz.brumm.domain.model.AuditQuery;
import biz.brumm.domain.model.AuditVerification;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.AuditWriteException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AuditRestController.class)
class AuditRestControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuditService auditService;

    @Test
    void eventsReturnFilteredPageAsJson() throws Exception {
        AuditEvent event = new AuditEvent(7, Instant.parse("2026-12-22T10:00:00Z"), "system", "s-1",
                "tool.call", "readFile", AuditOutcome.BLOCKED, Map.of("reason", "hook"),
                "0".repeat(64), "a".repeat(64));
        when(auditService.query(any())).thenReturn(new AuditPage(List.of(event), 1, 20, 21));

        mockMvc.perform(get("/api/v1/audit/events")
                        .param("from", "2026-12-01T00:00:00Z")
                        .param("to", "2026-12-31T00:00:00Z")
                        .param("eventType", "tool.call")
                        .param("outcome", "blocked")
                        .param("actor", "system")
                        .param("page", "1")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[0].sequence").value(7))
                .andExpect(jsonPath("$.events[0].outcome").value("BLOCKED"))
                .andExpect(jsonPath("$.events[0].metadata.reason").value("hook"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(21))
                .andExpect(jsonPath("$.totalPages").value(2));

        ArgumentCaptor<AuditQuery> captor = ArgumentCaptor.forClass(AuditQuery.class);
        verify(auditService).query(captor.capture());
        AuditQuery query = captor.getValue();
        assertThat(query.from()).isEqualTo(Instant.parse("2026-12-01T00:00:00Z"));
        assertThat(query.to()).isEqualTo(Instant.parse("2026-12-31T00:00:00Z"));
        assertThat(query.eventType()).isEqualTo("tool.call");
        assertThat(query.outcome()).isEqualTo(AuditOutcome.BLOCKED);
        assertThat(query.actor()).isEqualTo("system");
        assertThat(query.page()).isEqualTo(1);
        assertThat(query.size()).isEqualTo(20);
    }

    @Test
    void eventsUseDefaultsWithoutParameters() throws Exception {
        when(auditService.query(any())).thenReturn(new AuditPage(List.of(), 0, 50, 0));

        mockMvc.perform(get("/api/v1/audit/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events").isEmpty())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(50))
                .andExpect(jsonPath("$.totalPages").value(0));

        ArgumentCaptor<AuditQuery> captor = ArgumentCaptor.forClass(AuditQuery.class);
        verify(auditService).query(captor.capture());
        assertThat(captor.getValue().page()).isZero();
        assertThat(captor.getValue().size()).isEqualTo(AuditQuery.DEFAULT_SIZE);
        assertThat(captor.getValue().eventType()).isNull();
    }

    @Test
    void eventsRejectInvalidQueryParameters() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events").param("from", "kein-datum"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/audit/events").param("outcome", "UNKNOWN"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/audit/events").param("page", "-1"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/audit/events").param("size", "500"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void verifyReturnsVerificationResult() throws Exception {
        when(auditService.verify()).thenReturn(AuditVerification.valid(5, 1, 5));

        mockMvc.perform(get("/api/v1/audit/verify"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.checkedEvents").value(5))
                .andExpect(jsonPath("$.firstSequence").value(1))
                .andExpect(jsonPath("$.lastSequence").value(5))
                .andExpect(jsonPath("$.failure").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void verifyReportsFailure() throws Exception {
        when(auditService.verify()).thenReturn(
                AuditVerification.invalid(2, 1, 2, "Manipulation erkannt bei Sequenz 2."));

        mockMvc.perform(get("/api/v1/audit/verify"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.failure").value("Manipulation erkannt bei Sequenz 2."));
    }

    @Test
    void auditWriteFailureReturns503() throws Exception {
        when(auditService.verify()).thenThrow(new AuditWriteException("db kaputt", new RuntimeException()));

        mockMvc.perform(get("/api/v1/audit/verify"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("db kaputt")));
    }
}
