package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.AuditEvent;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.AuditPage;
import biz.brumm.domain.model.AuditQuery;
import biz.brumm.domain.service.AuditService;
import org.junit.jupiter.api.Test;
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
class AuditApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private AuditService auditService;

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode postForJson(String path, String body) throws Exception {
        MvcResult result = mockMvc.perform(post(path)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        return mapper.readTree(result.getResponse().getContentAsString());
    }

    private List<AuditEvent> events(String eventType, AuditOutcome outcome) {
        AuditPage page = auditService.query(AuditQuery.of(null, null, eventType, outcome, null, 0, 200));
        return page.events();
    }

    private String createToken(String name) throws Exception {
        return postForJson("/api/v1/auth/tokens", "{\"name\":\"" + name + "\"}").get("token").asString();
    }

    @Test
    void auditEndpointsRequireAuthAndFailedAuthIsAudited() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/audit/verify")
                        .header("Authorization", "Bearer ungueltig"))
                .andExpect(status().isUnauthorized());

        List<AuditEvent> failures = events("auth.failed", AuditOutcome.BLOCKED);
        assertThat(failures).anySatisfy(event -> {
            assertThat(event.actor()).isEqualTo("anonymous");
            assertThat(event.metadata()).containsEntry("reason", "missing_or_invalid_header");
        });
        assertThat(failures).anySatisfy(event -> {
            assertThat(event.metadata()).containsEntry("reason", "invalid_token");
            assertThat(event.metadata().get("path")).isEqualTo("/api/v1/audit/verify");
        });
        assertThat(failures).allSatisfy(event -> assertThat(event.metadata().get("path")).doesNotContain("ungueltig"));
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
        assertThat(created).anySatisfy(event -> {
            assertThat(event.metadata()).containsEntry("tokenName", "audit-integration");
            assertThat(event.metadata()).containsKey("tokenId");
            assertThat(event.metadata().get("tokenId")).isNotBlank();
        });
        assertThat(created).allSatisfy(event -> {
            assertThat(event.actor()).doesNotContain(rawToken);
            assertThat(event.target()).doesNotContain(rawToken);
            assertThat(event.metadataJson()).doesNotContain(rawToken);
        });

        MvcResult list = mockMvc.perform(get("/api/v1/auth/tokens"))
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

        mockMvc.perform(delete("/api/v1/auth/tokens/" + tokenId))
                .andExpect(status().isOk());

        List<AuditEvent> deleted = events("auth.token_deleted", AuditOutcome.ALLOWED);
        String deletedId = tokenId;
        assertThat(deleted).anySatisfy(event -> {
            assertThat(event.target()).isEqualTo("token:" + deletedId);
            assertThat(event.metadata()).containsEntry("tokenId", deletedId);
        });
    }

    @Test
    void remoteControlBlockIsAuditedWithAuthenticatedActor() throws Exception {
        String rawToken = createToken("remote-control-audit");

        mockMvc.perform(get("/api/v1/browser/relays")
                        .header("Authorization", "Bearer " + rawToken))
                .andExpect(status().isForbidden());

        List<AuditEvent> blocked = events("remote_control.access", AuditOutcome.BLOCKED);
        assertThat(blocked).anySatisfy(event -> {
            assertThat(event.target()).isEqualTo("/api/v1/browser/relays");
            assertThat(event.actor()).startsWith("token:");
            assertThat(event.metadata())
                    .containsEntry("method", "GET")
                    .containsEntry("reason", "disabled");
        });
    }

    @Test
    void configApplyIsAudited() throws Exception {
        String rawToken = createToken("config-apply-audit");
        mockMvc.perform(post("/api/v1/config.apply")
                        .header("Authorization", "Bearer " + rawToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("skipped"));

        List<AuditEvent> applied = events("config.apply", AuditOutcome.ALLOWED);
        assertThat(applied).anySatisfy(event -> {
            assertThat(event.target()).isEqualTo("openclaw.json");
            assertThat(event.metadata()).containsEntry("status", "skipped");
        });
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
