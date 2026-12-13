package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.HealthCheck;
import biz.brumm.domain.model.HealthReport;
import biz.brumm.domain.service.HealthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(GatewayRestController.class)
class GatewayRestControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private HealthService healthService;

    @Test
    void getStatusReturnsRunningStatus() throws Exception {
        mockMvc.perform(get("/api/v1/gateway/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("running"))
                .andExpect(jsonPath("$.startedAt").isNotEmpty())
                .andExpect(jsonPath("$.uptime").isNumber());
    }

    @Test
    void getInfoReturnsSystemInformation() throws Exception {
        mockMvc.perform(get("/api/v1/gateway/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("jclaw"))
                .andExpect(jsonPath("$.serverPort").isNumber())
                .andExpect(jsonPath("$.config.maxIterations").isNumber())
                .andExpect(jsonPath("$.config.sessionResetMode").isNotEmpty());
    }

    @Test
    void healthIsUpWithoutTouchingTheDependencies() throws Exception {
        mockMvc.perform(get("/api/v1/gateway/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.uptime").isNumber());
    }

    @Test
    void readyReturnsOkAndTheChecksWhenEverythingIsHealthy() throws Exception {
        when(healthService.readiness()).thenReturn(new HealthReport(true, List.of(
                HealthCheck.up("database", "Abfrage erfolgreich"),
                HealthCheck.up("model", "Ollama erreichbar")), Instant.parse("2026-12-13T10:00:00Z")));

        mockMvc.perform(get("/api/v1/gateway/ready"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.checkedAt").value("2026-12-13T10:00:00Z"))
                .andExpect(jsonPath("$.checks.database.status").value("UP"))
                .andExpect(jsonPath("$.checks.model.status").value("UP"));
    }

    @Test
    void readyReturnsServiceUnavailableWhenACheckIsDown() throws Exception {
        when(healthService.readiness()).thenReturn(new HealthReport(false, List.of(
                HealthCheck.up("database", "Abfrage erfolgreich"),
                HealthCheck.down("model", "Modell 'qwen3:8b' fehlt (1 geladen)")),
                Instant.parse("2026-12-13T10:00:00Z")));

        mockMvc.perform(get("/api/v1/gateway/ready"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.checks.model.status").value("DOWN"))
                .andExpect(jsonPath("$.checks.model.detail").value("Modell 'qwen3:8b' fehlt (1 geladen)"))
                .andExpect(jsonPath("$.checks.database.status").value("UP"));
    }
}
