package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.AuditEvent;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.AuditPage;
import biz.brumm.domain.model.AuditQuery;
import biz.brumm.domain.model.AuditVerification;
import biz.brumm.domain.service.AuditService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * REST-API fuer das Audit-Ledger: gefilterte, paginierte Abfrage und Integritaetspruefung.
 * Die Endpunkte liegen unter {@code /api/v1/audit/**} und sind damit bei aktivierter
 * Authentifizierung ({@code jclaw.auth.enabled=true}) token-geschuetzt.
 */
@RestController
@RequestMapping("/api/v1/audit")
public class AuditRestController {

    private final AuditService auditService;

    public AuditRestController(AuditService auditService) {
        this.auditService = auditService;
    }

    /**
     * Abfrage von Audit-Ereignissen (neueste zuerst). Filter: Zeitraum ({@code from}/{@code to},
     * ISO-8601), {@code eventType}, {@code outcome} und {@code actor}; Pagination ueber
     * {@code page}/{@code size}.
     */
    @GetMapping("/events")
    public ResponseEntity<Map<String, Object>> events(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        AuditQuery query = AuditQuery.of(parseInstant(from, "from"), parseInstant(to, "to"),
                eventType, parseOutcome(outcome), actor, page, size);
        AuditPage result = auditService.query(query);
        List<Map<String, Object>> events = result.events().stream().map(this::eventToMap).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("events", events);
        body.put("page", result.page());
        body.put("size", result.size());
        body.put("totalElements", result.totalElements());
        body.put("totalPages", result.totalPages());
        return ResponseEntity.ok(body);
    }

    /** Prueft Sequenz, Hash-Kette und Anchor des Ledgers. */
    @GetMapping("/verify")
    public Map<String, Object> verify() {
        AuditVerification verification = auditService.verify();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("valid", verification.valid());
        body.put("checkedEvents", verification.checkedEvents());
        body.put("firstSequence", verification.firstSequence());
        body.put("lastSequence", verification.lastSequence());
        body.put("failure", verification.failure());
        return body;
    }

    private Map<String, Object> eventToMap(AuditEvent event) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("sequence", event.sequence());
        map.put("timestamp", event.timestamp() == null ? null : event.timestamp().toString());
        map.put("actor", event.actor());
        map.put("sessionId", event.sessionId());
        map.put("eventType", event.eventType());
        map.put("target", event.target());
        map.put("outcome", event.outcome() == null ? "UNKNOWN" : event.outcome().name());
        map.put("metadata", event.metadata());
        map.put("prevHash", event.prevHash());
        map.put("entryHash", event.entryHash());
        return map;
    }

    private static Instant parseInstant(String value, String parameter) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value.trim());
        } catch (DateTimeParseException _) {
            throw new IllegalArgumentException(parameter + " muss ein ISO-8601-Zeitpunkt sein (z. B. 2026-12-22T10:00:00Z).");
        }
    }

    private static AuditOutcome parseOutcome(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return AuditOutcome.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException _) {
            throw new IllegalArgumentException("outcome muss ALLOWED, BLOCKED oder FAILED sein.");
        }
    }
}
