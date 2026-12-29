package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.AuditEvent;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.AuditPage;
import biz.brumm.domain.model.AuditQuery;
import biz.brumm.domain.service.AuditService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integrationstest des Audit-Ledgers im vollstaendigen Spring-Kontext: Auth-Schutz der
 * Audit-Endpunkte, fehlgeschlagene Authentifizierung, Token-Lebenszyklus, Remote-Control-
 * Blockade und Config-Apply werden im persistenten Ledger festgehalten.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:auditapi;DB_CLOSE_DELAY=-1",
        "jclaw.security.audit.enabled=true",
        "jclaw.auth.enabled=true",
        "jclaw.config.dir=./nonexistent-audit-config-dir"
})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuditApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private AuditService auditService;

    private final ObjectMapper mapper = new ObjectMapper();
    private String adminToken;

    private JsonNode postForJson(String path, String body, String token) throws Exception {
        var request = post(path)
                .contentType("application/json")
                .content(body);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        MvcResult result = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn();
        return mapper.readTree(result.getResponse().getContentAsString());
    }

    private String systemToken() throws Exception {
        if (adminToken == null) {
            // Bootstrap: erster Token ueber Loopback, danach nur noch mit gueltigem System-Token.
            adminToken = postForJson("/api/v1/auth/tokens",
                    "{\"name\":\"audit-admin\",\"role\":\"system\"}", null)
                    .get("token").asString();
        }
        return adminToken;
    }

    private List<AuditEvent> events(String eventType, AuditOutcome outcome) {
        AuditPage page = auditService.query(AuditQuery.of(null, null, eventType, outcome, null, 0, 200));
        return page.events();
    }

    private String createToken(String name) throws Exception {
        return postForJson("/api/v1/auth/tokens", "{\"name\":\"" + name + "\"}", systemToken())
                .get("token").asString();
    }

    @Test
    void auditEndpointsRequireAuthAndFailedAuthIsAudited() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/audit/verify")
                        .header("Authorization", "Bearer ungueltig"))
                .andExpect(status().isUnauthorized());

        List<AuditEvent> failures = events("auth.failed", AuditOutcome.BLOCKED);
        assertThat(failures)
                .anyMatch(event -> "anonymous".equals(event.actor())
                        && "missing_or_invalid_header".equals(event.metadata().get("reason")))
                .anyMatch(event -> "invalid_token".equals(event.metadata().get("reason"))
                        && "/api/v1/audit/verify".equals(event.metadata().get("path")))
                .allMatch(event -> !event.metadata().get("path").contains("ungueltig"));
    }

    @Test
    void tokenLifecycleIsAuditedWithoutRawTokenAndAuditApiWorksWithToken() throws Exception {
        String rawToken = createToken("audit-integration");

        mockMvc.perform(get("/api/v1/audit/events")
                        .header("Authorization", "Bearer " + rawToken)
                        .param("eventType", "auth.token_created")
                        .param("outcome", "ALLOWED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[0].eventType").value("auth.token_created"))
                .andExpect(jsonPath("$.events[0].actor").value("system"))
                .andExpect(jsonPath("$.events[0].metadata.tokenName").value("audit-integration"))
                .andExpect(jsonPath("$.totalElements").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
        mockMvc.perform(get("/api/v1/audit/verify").header("Authorization", "Bearer " + rawToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));

        List<AuditEvent> created = events("auth.token_created", AuditOutcome.ALLOWED);
        assertThat(created)
                .anyMatch(event -> "audit-integration".equals(event.metadata().get("tokenName"))
                        && event.metadata().get("tokenId") != null
                        && !event.metadata().get("tokenId").isBlank())
                .noneMatch(event -> event.actor().contains(rawToken)
                        || event.target().contains(rawToken)
                        || event.metadataJson().contains(rawToken));

        MvcResult list = mockMvc.perform(get("/api/v1/auth/tokens")
                        .header("Authorization", "Bearer " + systemToken()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode tokens = mapper.readTree(list.getResponse().getContentAsString());
        String tokenId = null;
        for (JsonNode token : tokens) {
            if ("audit-integration".equals(token.get("name").asString())) {
                tokenId = token.get("id").asString();
            }
        }
        assertThat(tokenId).isNotBlank();

        mockMvc.perform(delete("/api/v1/auth/tokens/" + tokenId)
                        .header("Authorization", "Bearer " + systemToken()))
                .andExpect(status().isOk());

        List<AuditEvent> deleted = events("auth.token_deleted", AuditOutcome.ALLOWED);
        String deletedId = tokenId;
        assertThat(deleted).anyMatch(event -> ("token:" + deletedId).equals(event.target())
                && deletedId.equals(event.metadata().get("tokenId")));
    }

    @Test
    void remoteControlBlockIsAuditedWithAuthenticatedActor() throws Exception {
        String rawToken = createToken("remote-control-audit");

        mockMvc.perform(get("/api/v1/browser/relays")
                        .header("Authorization", "Bearer " + rawToken))
                .andExpect(status().isForbidden());

        List<AuditEvent> blocked = events("remote_control.access", AuditOutcome.BLOCKED);
        assertThat(blocked).anyMatch(event -> "/api/v1/browser/relays".equals(event.target())
                && event.actor().startsWith("token:")
                && "GET".equals(event.metadata().get("method"))
                && "disabled".equals(event.metadata().get("reason")));
    }

    @Test
    void configApplyIsAudited() throws Exception {
        String rawToken = createToken("config-apply-audit");
        mockMvc.perform(post("/api/v1/config.apply")
                        .header("Authorization", "Bearer " + rawToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("skipped"));

        List<AuditEvent> applied = events("config.apply", AuditOutcome.ALLOWED);
        assertThat(applied).anyMatch(event -> "openclaw.json".equals(event.target())
                && "skipped".equals(event.metadata().get("status")));
    }

    @Test
    void verifyReportsValidChainAfterIntegrationEvents() throws Exception {
        String rawToken = createToken("verify-chain");

        mockMvc.perform(get("/api/v1/audit/verify")
                        .header("Authorization", "Bearer " + rawToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.checkedEvents").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
    }
}
