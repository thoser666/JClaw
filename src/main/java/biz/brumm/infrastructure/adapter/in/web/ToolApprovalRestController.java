package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.TaintSource;
import biz.brumm.domain.model.ToolApprovalRequest;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.ToolApprovalService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Operator-Endpunkte fuer Freigaben schreibender Tool-Aufrufe in tainted Laeufen (Issue #61).
 * Die Endpunkte liegen unter {@code /api/v1/tool-approvals/**} und sind damit bei aktivierter
 * Authentifizierung ({@code jclaw.auth.enabled=true}) token-geschuetzt. Eine Freigabe oder
 * Ablehnung aendert nur den Status; es gibt keine automatische Tool-Ausfuehrung.
 */
@RestController
@RequestMapping("/api/v1/tool-approvals")
public class ToolApprovalRestController {

    private final ToolApprovalService approvalService;

    public ToolApprovalRestController(ToolApprovalService approvalService) {
        this.approvalService = approvalService;
    }

    /** Listet offene (nicht abgelaufene) Freigabeanfragen. */
    @GetMapping
    public List<Map<String, Object>> pending() {
        return approvalService.pending().stream().map(ToolApprovalRestController::toMap).toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> get(@PathVariable String id) {
        return approvalService.findById(id)
                .map(request -> ResponseEntity.ok(toMap(request)))
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/approve")
    public Map<String, Object> approve(@PathVariable String id, HttpServletRequest request) {
        return toMap(approvalService.approve(id, actorOf(request)));
    }

    @PostMapping("/{id}/reject")
    public Map<String, Object> reject(@PathVariable String id, HttpServletRequest request) {
        return toMap(approvalService.reject(id, actorOf(request)));
    }

    private static String actorOf(HttpServletRequest request) {
        Object actor = request.getAttribute(AuthInterceptor.ACTOR_ATTRIBUTE);
        if (actor instanceof String value && !value.isBlank()) {
            return value;
        }
        return AuditService.ANONYMOUS_ACTOR;
    }

    private static Map<String, Object> toMap(ToolApprovalRequest request) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", request.id());
        map.put("runId", request.runId());
        map.put("toolName", request.toolName());
        map.put("argumentHash", request.argumentHash());
        map.put("argumentSummary", request.argumentSummary());
        map.put("taintSources", request.taintSources().stream().map(ToolApprovalRestController::sourceToMap).toList());
        map.put("status", request.status().name());
        map.put("createdAt", request.createdAt() == null ? null : request.createdAt().toString());
        map.put("expiresAt", request.expiresAt() == null ? null : request.expiresAt().toString());
        map.put("decidedAt", request.decidedAt() == null ? null : request.decidedAt().toString());
        map.put("decidedBy", request.decidedBy());
        map.put("usedAt", request.usedAt() == null ? null : request.usedAt().toString());
        return map;
    }

    private static Map<String, Object> sourceToMap(TaintSource source) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("kind", source.kind().name());
        map.put("toolName", source.toolName());
        map.put("timestamp", source.timestamp() == null ? null : source.timestamp().toString());
        map.put("reference", source.reference());
        return map;
    }
}
