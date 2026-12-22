package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.AuditEvent;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.AuditQuery;
import biz.brumm.domain.service.AuditService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Prueft, dass ein erlaubter Remote-Control-Zugriff im Audit-Ledger als ALLOWED erscheint
 * und die Kette danach weiterhin gueltig ist.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:auditremotecontrol;DB_CLOSE_DELAY=-1",
        "jclaw.security.audit.enabled=true",
        "jclaw.security.remote-control.enabled=true",
        "jclaw.security.remote-control.allow-unauthenticated=true"
})
@AutoConfigureMockMvc
class AuditRemoteControlIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private AuditService auditService;

    @Test
    void allowedRemoteControlAccessIsAudited() throws Exception {
        mockMvc.perform(get("/api/v1/browser/relays"))
                .andExpect(status().isOk());

        var events = auditService.query(AuditQuery.of(null, null, "remote_control.access",
                AuditOutcome.ALLOWED, null, 0, 50)).events();
        AuditEvent match = events.stream().filter(event -> "/api/v1/browser/relays".equals(event.target()))
                .findFirst().orElseThrow();
        assertThat(match.actor()).isEqualTo("anonymous");
        assertThat(match.metadata()).containsEntry("method", "GET");
        assertThat(match.metadata()).doesNotContainKey("reason");
        assertThat(auditService.verify().valid()).isTrue();
    }
}
