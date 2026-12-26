package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.AutomationRun;
import biz.brumm.domain.model.RunKind;
import biz.brumm.domain.model.RunStatus;
import biz.brumm.domain.model.RunTrajectory;
import biz.brumm.domain.model.TokenUsage;
import biz.brumm.domain.model.ToolInvocation;
import biz.brumm.domain.port.out.AutomationRunStore;
import biz.brumm.domain.service.RunHistoryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(RunHistoryRestController.class)
class RunHistoryRestControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RunHistoryService runHistoryService;

    @MockitoBean
    private AutomationRunStore automationRunStore;

    private static final Instant NOW = Instant.parse("2026-12-26T10:00:00Z");

    private static final RunTrajectory RUN = new RunTrajectory("run-1", RunKind.TURN, "s1", RunStatus.COMPLETED,
            NOW.minusSeconds(1), NOW, "Prompt", "Antwort",
            List.of(new ToolInvocation("calculate", "{}", "4")), 2, new TokenUsage(5, 7), null, 42);

    @Test
    void listReturnsRunsFilteredBySession() throws Exception {
        when(runHistoryService.findBySession("s1", null)).thenReturn(List.of(RUN));

        mockMvc.perform(get("/api/v1/run-history").param("sessionId", "s1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].runId").value("run-1"))
                .andExpect(jsonPath("$[0].status").value("COMPLETED"))
                .andExpect(jsonPath("$[0].toolInvocations[0].name").value("calculate"))
                .andExpect(jsonPath("$[0].usage.totalTokens").value(12))
                .andExpect(jsonPath("$[0].sizeBytes").value(42));
    }

    @Test
    void getReturnsRunOrNotFound() throws Exception {
        when(runHistoryService.findById("run-1")).thenReturn(Optional.of(RUN));
        when(runHistoryService.findById("missing")).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/v1/run-history/run-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completion").value("Antwort"));
        mockMvc.perform(get("/api/v1/run-history/missing"))
                .andExpect(status().isNotFound());
    }

    @Test
    void automationsReturnClaimsWithStatus() throws Exception {
        AutomationRun claim = new AutomationRun("cron:job-1:123", RunKind.CRON_JOB, "job-1",
                RunStatus.INTERRUPTED, NOW, NOW.plusSeconds(5));
        when(automationRunStore.findRecent(50)).thenReturn(List.of(claim));

        mockMvc.perform(get("/api/v1/run-history/automations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].runKey").value("cron:job-1:123"))
                .andExpect(jsonPath("$[0].status").value("INTERRUPTED"));
    }
}
