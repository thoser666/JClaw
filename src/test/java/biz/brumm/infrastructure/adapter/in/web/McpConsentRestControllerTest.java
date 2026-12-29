package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.McpConsentOverview;
import biz.brumm.domain.model.McpConsentStatus;
import biz.brumm.domain.model.McpServerConsentView;
import biz.brumm.domain.model.McpToolConsentView;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.McpConsentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(McpConsentRestController.class)
@Import(GlobalExceptionHandler.class)
class McpConsentRestControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private McpConsentService consentService;

    private static McpServerConsentView serverView(McpConsentStatus status) {
        return new McpServerConsentView("math", "math-server", status, NOW, "token:op");
    }

    private static McpToolConsentView toolView(McpConsentStatus status) {
        return new McpToolConsentView("math", "math-server_add", "add", "Adds two numbers", false,
                status, NOW, "token:op");
    }

    @Test
    void overviewListsRequiredServersAndTools() throws Exception {
        when(consentService.overview()).thenReturn(new McpConsentOverview(true,
                List.of(serverView(McpConsentStatus.PENDING)),
                List.of(toolView(McpConsentStatus.APPROVED))));

        mockMvc.perform(get("/api/v1/mcp/consent"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.required").value(true))
                .andExpect(jsonPath("$.servers[0].serverId").value("math"))
                .andExpect(jsonPath("$.servers[0].status").value("PENDING"))
                .andExpect(jsonPath("$.tools[0].toolName").value("math-server_add"))
                .andExpect(jsonPath("$.tools[0].rawToolName").value("add"))
                .andExpect(jsonPath("$.tools[0].readOnlyHint").value(false))
                .andExpect(jsonPath("$.tools[0].status").value("APPROVED"));
    }

    @Test
    void decideServerUsesAuthenticatedActor() throws Exception {
        when(consentService.decideServer("math", McpConsentStatus.APPROVED, "token:op"))
                .thenReturn(Optional.of(serverView(McpConsentStatus.APPROVED)));

        mockMvc.perform(post("/api/v1/mcp/consent/servers/math")
                        .requestAttr(AuthInterceptor.ACTOR_ATTRIBUTE, "token:op")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serverId").value("math"))
                .andExpect(jsonPath("$.status").value("APPROVED"));

        verify(consentService).decideServer("math", McpConsentStatus.APPROVED, "token:op");
    }

    @Test
    void decideToolUsesAnonymousActorAndAcceptsDecisionField() throws Exception {
        when(consentService.decideTool("math-server_add", McpConsentStatus.REJECTED, AuditService.ANONYMOUS_ACTOR))
                .thenReturn(Optional.of(toolView(McpConsentStatus.REJECTED)));

        mockMvc.perform(post("/api/v1/mcp/consent/tools/math-server_add")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"rejected\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        verify(consentService).decideTool("math-server_add", McpConsentStatus.REJECTED,
                AuditService.ANONYMOUS_ACTOR);
    }

    @Test
    void unknownServersAndToolsReturnNotFound() throws Exception {
        when(consentService.decideServer(anyString(), any(), anyString())).thenReturn(Optional.empty());
        when(consentService.decideTool(anyString(), any(), anyString())).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/v1/mcp/consent/servers/missing")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/mcp/consent/tools/missing")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void invalidOrMissingDecisionReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/v1/mcp/consent/servers/math")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PENDING\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Ungueltiger Status: nur APPROVED oder REJECTED erlaubt."));
        mockMvc.perform(post("/api/v1/mcp/consent/servers/math")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"MAYBE\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/mcp/consent/servers/math")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Feld 'decision' ist erforderlich (APPROVED oder REJECTED)."));
        mockMvc.perform(post("/api/v1/mcp/consent/tools/math-server_add")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"\"}"))
                .andExpect(status().isBadRequest());
    }
}
