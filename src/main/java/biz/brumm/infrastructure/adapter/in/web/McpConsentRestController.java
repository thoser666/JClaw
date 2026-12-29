package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.McpConsentOverview;
import biz.brumm.domain.model.McpConsentStatus;
import biz.brumm.domain.model.McpServerConsentView;
import biz.brumm.domain.model.McpToolConsentView;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.McpConsentService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;
import java.util.Map;

/**
 * Operator-Endpunkte fuer die MCP-Freigabe (Issue #66). Server und Tools werden mit
 * {@code APPROVED} freigegeben oder mit {@code REJECTED} widerrufen; ein Server-Widerruf
 * setzt alle seine Tools auf {@code REJECTED}. Bei {@code jclaw.auth.enabled=true} sind die
 * Endpunkte token- und rollengeschuetzt (System-Rolle).
 */
@RestController
@RequestMapping("/api/v1/mcp/consent")
public class McpConsentRestController {

    private final McpConsentService consentService;

    public McpConsentRestController(McpConsentService consentService) {
        this.consentService = consentService;
    }

    @GetMapping
    public McpConsentOverview overview() {
        return consentService.overview();
    }

    @PostMapping("/servers/{server}")
    public ResponseEntity<McpServerConsentView> decideServer(@PathVariable String server,
                                                             @RequestBody(required = false) Map<String, String> body,
                                                             HttpServletRequest request) {
        McpConsentStatus decision = decisionOf(body);
        return consentService.decideServer(server, decision, actorOf(request))
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/tools/{tool}")
    public ResponseEntity<McpToolConsentView> decideTool(@PathVariable String tool,
                                                         @RequestBody(required = false) Map<String, String> body,
                                                         HttpServletRequest request) {
        McpConsentStatus decision = decisionOf(body);
        return consentService.decideTool(tool, decision, actorOf(request))
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private static McpConsentStatus decisionOf(Map<String, String> body) {
        String raw = null;
        if (body != null) {
            raw = body.get("decision") == null ? body.get("status") : body.get("decision");
        }
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Feld 'decision' ist erforderlich (APPROVED oder REJECTED).");
        }
        McpConsentStatus status;
        try {
            status = McpConsentStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException _) {
            throw new IllegalArgumentException("Ungueltiger Status: nur APPROVED oder REJECTED erlaubt.");
        }
        if (status == McpConsentStatus.PENDING) {
            throw new IllegalArgumentException("Ungueltiger Status: nur APPROVED oder REJECTED erlaubt.");
        }
        return status;
    }

    private static String actorOf(HttpServletRequest request) {
        Object actor = request.getAttribute(AuthInterceptor.ACTOR_ATTRIBUTE);
        if (actor instanceof String value && !value.isBlank()) {
            return value;
        }
        return AuditService.ANONYMOUS_ACTOR;
    }
}
