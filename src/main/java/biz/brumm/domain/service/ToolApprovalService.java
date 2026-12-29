package biz.brumm.domain.service;

import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.TaintSource;
import biz.brumm.domain.model.ToolApprovalGateResult;
import biz.brumm.domain.model.ToolApprovalRequest;
import biz.brumm.domain.model.ToolApprovalStatus;
import biz.brumm.domain.port.out.ToolApprovalStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Freigabe-Gate fuer schreibende Tool-Aufrufe in tainted Laeufen (Issue #61, Teil 2).
 *
 * <p>In einem tainted Lauf braucht jedes schreibende Tool (Standardliste, konfigurierte
 * Zusatztools, MCP-Tools ohne {@code readOnlyHint} und unbekannte Tools) eine gueltige
 * Operator-Freigabe. Ohne Freigabe wird der Aufruf nicht ausgefuehrt; stattdessen entsteht
 * eine persistente {@code PENDING}-Anfrage mit Ablaufzeit. Eine Freigabe gilt nur fuer genau
 * diesen Lauf, Toolnamen und Argument-Hash und ist single-use.</p>
 */
@Service
public class ToolApprovalService {

    private static final Logger log = LoggerFactory.getLogger(ToolApprovalService.class);

    /** Standardliste schreibender Tools; bleibt immer schreibend. */
    public static final Set<String> DEFAULT_WRITE_TOOLS = Set.of(
            "runCommand", "writeFile", "apply_patch", "create_goal", "update_goal");

    /** Ausdruecklich read-only Tools, die in tainted Laeufen ohne Freigabe laufen duerfen. */
    public static final Set<String> READ_ONLY_TOOLS = Set.of(
            "web_fetch", "web_search", "readFile", "listDirectory", "glob", "grep",
            "calculate", "getCurrentDateTime");

    static final int MAX_SUMMARY_LENGTH = 200;
    private static final String SYSTEM_ACTOR = "system";
    private static final String AGENT_ACTOR = "agent";
    private static final String UNKNOWN_RUN_ID = "run-unbekannt";
    private static final String EMPTY_ARGUMENTS = "{}";
    private static final String META_APPROVAL_ID = "approvalId";
    private static final String META_RUN_ID = "runId";
    private static final String META_TOOL = "tool";
    private static final String META_ARGUMENT_HASH = "argumentHash";
    private static final String META_STATUS = "status";
    private static final String META_RESULT_STATE = "resultState";
    private static final String META_SOURCES = "sources";

    private final ToolApprovalStore store;
    private final TaintTracker taintTracker;
    private final AuditService auditService;
    private final CredentialLeakGuard credentialLeakGuard;
    private final Clock clock;
    private final Set<String> configuredWriteTools;

    @Autowired
    public ToolApprovalService(ToolApprovalStore store, TaintTracker taintTracker, AuditService auditService,
                               CredentialLeakGuard credentialLeakGuard, Clock clock) {
        this.store = store;
        this.taintTracker = taintTracker == null ? TaintTracker.disabled() : taintTracker;
        this.auditService = auditService;
        this.credentialLeakGuard = credentialLeakGuard;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.configuredWriteTools = Set.copyOf(this.taintTracker.properties().writeTools());
    }

    public boolean isEnabled() {
        return taintTracker.isEnabled();
    }

    /**
     * Klassifiziert ein Tool fuer tainted Laeufe: Standard- und konfigurierte Schreibtools
     * sind schreibend, ausdrueckliche Read-only-Tools und MCP-Tools mit {@code readOnlyHint}
     * sind read-only. Alles Unbekannte gilt fail-closed als schreibend.
     */
    public boolean isWriteTool(String toolName, boolean readOnlyHint) {
        if (toolName == null || toolName.isBlank()) {
            return true;
        }
        if (DEFAULT_WRITE_TOOLS.contains(toolName) || configuredWriteTools.contains(toolName)) {
            return true;
        }
        if (readOnlyHint) {
            return false;
        }
        return !READ_ONLY_TOOLS.contains(toolName);
    }

    /**
     * Prueft vor der Ausfuehrung, ob ein Tool-Aufruf erlaubt ist. In einem tainted Lauf
     * blockiert ein schreibendes Tool ohne gueltige Freigabe: es wird eine persistente
     * {@code PENDING}-Anfrage angelegt (oder eine offene wiederverwendet) und eine Meldung
     * mit der Freigabe-ID zurueckgegeben. Eine passende {@code APPROVED}-Anfrage wird atomar
     * verbraucht und erlaubt genau diesen einen Aufruf.
     */
    public ToolApprovalGateResult authorize(String toolName, String arguments, boolean readOnlyHint) {
        if (!isEnabled() || !TaintContext.isTainted() || !isWriteTool(toolName, readOnlyHint)) {
            return ToolApprovalGateResult.notRequired();
        }
        String runId = currentRunId();
        String argumentHash = argumentHash(arguments);
        Instant now = clock.instant();
        ToolApprovalGateResult consumed = consumeApproved(runId, toolName, argumentHash, now);
        if (consumed != null) {
            return consumed;
        }
        ToolApprovalRequest pending = findOrCreatePending(runId, toolName, arguments, argumentHash, now);
        auditBlocked(pending);
        log.warn("Tainted Lauf '{}': schreibendes Tool '{}' blockiert bis zur Operator-Freigabe '{}'.",
                runId, toolName, pending.id());
        return ToolApprovalGateResult.blocked(pending.id(), runId, toolName, argumentHash,
                blockedMessage(toolName, pending.id()));
    }

    /** Liefert alle offenen Anfragen; abgelaufene werden dabei als {@code EXPIRED} markiert. */
    public List<ToolApprovalRequest> pending() {
        Instant now = clock.instant();
        List<ToolApprovalRequest> open = new ArrayList<>();
        for (ToolApprovalRequest request : store.findByStatus(ToolApprovalStatus.PENDING)) {
            if (now.isBefore(request.expiresAt())) {
                open.add(request);
            } else {
                expire(request, now);
            }
        }
        return open;
    }

    public Optional<ToolApprovalRequest> findById(String id) {
        Optional<ToolApprovalRequest> found = store.findById(id);
        if (found.isPresent()) {
            expireIfNeeded(found.get(), clock.instant());
            return store.findById(id);
        }
        return Optional.empty();
    }

    public ToolApprovalRequest approve(String id, String actor) {
        return decide(id, ToolApprovalStatus.APPROVED, actor, AuditOutcome.ALLOWED,
                AuditEventTypes.TAINT_APPROVAL_GRANTED, "approved");
    }

    public ToolApprovalRequest reject(String id, String actor) {
        return decide(id, ToolApprovalStatus.REJECTED, actor, AuditOutcome.BLOCKED,
                AuditEventTypes.TAINT_APPROVAL_REJECTED, "rejected");
    }

    /** Protokolliert die Ausfuehrung eines durch Freigabe erlaubten Aufrufs (Erfolg/Fehler). */
    public void recordExecution(ToolApprovalGateResult gate, boolean success) {
        if (gate == null || !gate.usedApproval()) {
            return;
        }
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put(META_APPROVAL_ID, gate.approvalId());
        metadata.put(META_RUN_ID, gate.runId());
        metadata.put(META_TOOL, gate.toolName());
        metadata.put(META_ARGUMENT_HASH, gate.argumentHash());
        metadata.put(META_STATUS, ToolApprovalStatus.USED.name());
        metadata.put(META_RESULT_STATE, success ? "executed" : "failed");
        store.findById(gate.approvalId())
                .ifPresent(request -> metadata.put(META_SOURCES, summarizeSources(request.taintSources())));
        audit(AuditEventTypes.TAINT_TOOL_EXECUTED,
                success ? AuditOutcome.ALLOWED : AuditOutcome.FAILED,
                AGENT_ACTOR, gate.runId(), gate.toolName(), metadata);
        log.info("Freigabe '{}' verbraucht: Tool '{}' in Lauf '{}' {}.",
                gate.approvalId(), gate.toolName(), gate.runId(), success ? "ausgefuehrt" : "fehlgeschlagen");
    }

    /** SHA-256-Hash der exakten Argumentdarstellung als Hex-String. */
    public String argumentHash(String arguments) {
        String raw = arguments == null ? "" : arguments;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 ist nicht verfuegbar.", e);
        }
    }

    private ToolApprovalRequest decide(String id, ToolApprovalStatus target, String actor,
                                       AuditOutcome outcome, String eventType, String resultState) {
        ToolApprovalRequest request = store.findById(id)
                .orElseThrow(() -> new ToolApprovalException(
                        "Freigabeanfrage '" + id + "' nicht gefunden.", true));
        Instant now = clock.instant();
        ensureDecidable(request, now);
        String decidedBy = actor == null || actor.isBlank() ? SYSTEM_ACTOR : actor.strip();
        if (!store.transition(id, ToolApprovalStatus.PENDING, target, decidedBy, now)) {
            throw new ToolApprovalException(
                    "Freigabeanfrage '" + id + "' ist nicht mehr offen.", false);
        }
        ToolApprovalRequest updated = store.findById(id)
                .orElseThrow(() -> new ToolApprovalException(
                        "Freigabeanfrage '" + id + "' nicht gefunden.", true));
        audit(eventType, outcome, decidedBy, updated.runId(), updated.toolName(),
                requestMetadata(updated, resultState));
        log.info("Freigabeanfrage '{}' fuer Tool '{}' in Lauf '{}' durch '{}' {}.",
                updated.id(), safeLog(updated.toolName()), safeLog(updated.runId()),
                safeLog(decidedBy), resultState);
        return updated;
    }

    private void ensureDecidable(ToolApprovalRequest request, Instant now) {
        if (request.status() == ToolApprovalStatus.PENDING && !now.isBefore(request.expiresAt())) {
            expire(request, now);
            throw new ToolApprovalException(
                    "Freigabeanfrage '" + request.id() + "' ist abgelaufen.", false);
        }
        if (request.status() != ToolApprovalStatus.PENDING) {
            throw new ToolApprovalException(
                    "Freigabeanfrage '" + request.id() + "' hat den Status " + request.status()
                            + " und kann nicht entschieden werden.", false);
        }
    }

    private ToolApprovalGateResult consumeApproved(String runId, String toolName, String argumentHash,
                                                   Instant now) {
        Optional<ToolApprovalRequest> approved = store.findLatest(
                runId, toolName, argumentHash, ToolApprovalStatus.APPROVED);
        if (approved.isEmpty()) {
            return null;
        }
        ToolApprovalRequest request = approved.get();
        if (!now.isBefore(request.expiresAt())) {
            expire(request, now);
            return null;
        }
        if (!store.markUsed(request.id(), now)) {
            return null;
        }
        return ToolApprovalGateResult.allowedByApproval(request.id(), runId, toolName, argumentHash);
    }

    private ToolApprovalRequest findOrCreatePending(String runId, String toolName, String arguments,
                                                    String argumentHash, Instant now) {
        Optional<ToolApprovalRequest> existing = store.findLatest(
                runId, toolName, argumentHash, ToolApprovalStatus.PENDING);
        if (existing.isPresent()) {
            ToolApprovalRequest request = existing.get();
            if (now.isBefore(request.expiresAt())) {
                return request;
            }
            expire(request, now);
        }
        return createPending(runId, toolName, arguments, argumentHash, now);
    }

    private ToolApprovalRequest createPending(String runId, String toolName, String arguments,
                                              String argumentHash, Instant now) {
        List<TaintSource> sources = currentSources();
        ToolApprovalRequest request = ToolApprovalRequest.pending(
                UUID.randomUUID().toString(), runId, toolName, argumentHash,
                argumentSummary(arguments), sources, now, now.plus(taintTracker.properties().approvalTtl()));
        store.save(request);
        audit(AuditEventTypes.TAINT_APPROVAL_REQUESTED, AuditOutcome.BLOCKED, AGENT_ACTOR,
                runId, toolName, requestMetadata(request, "pending"));
        return request;
    }

    private void auditBlocked(ToolApprovalRequest request) {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put(META_APPROVAL_ID, request.id());
        metadata.put(META_RUN_ID, request.runId());
        metadata.put(META_TOOL, request.toolName());
        metadata.put(META_ARGUMENT_HASH, request.argumentHash());
        metadata.put(META_STATUS, request.status().name());
        metadata.put(META_RESULT_STATE, "blocked");
        metadata.put(META_SOURCES, summarizeSources(request.taintSources()));
        audit(AuditEventTypes.TAINT_TOOL_BLOCKED, AuditOutcome.BLOCKED, AGENT_ACTOR,
                request.runId(), request.toolName(), metadata);
    }

    private void expireIfNeeded(ToolApprovalRequest request, Instant now) {
        boolean active = request.status() == ToolApprovalStatus.PENDING
                || request.status() == ToolApprovalStatus.APPROVED;
        if (active && !now.isBefore(request.expiresAt())) {
            expire(request, now);
        }
    }

    private void expire(ToolApprovalRequest request, Instant now) {
        boolean active = request.status() == ToolApprovalStatus.PENDING
                || request.status() == ToolApprovalStatus.APPROVED;
        if (!active) {
            return;
        }
        if (!store.transition(request.id(), request.status(), ToolApprovalStatus.EXPIRED, SYSTEM_ACTOR, now)) {
            return;
        }
        AuditOutcome outcome = AuditOutcome.BLOCKED;
        audit(AuditEventTypes.TAINT_APPROVAL_EXPIRED, outcome, SYSTEM_ACTOR,
                request.runId(), request.toolName(), requestMetadata(request, "expired"));
        log.info("Freigabeanfrage '{}' fuer Tool '{}' in Lauf '{}' ist abgelaufen.",
                request.id(), request.toolName(), request.runId());
    }

    private Map<String, String> requestMetadata(ToolApprovalRequest request, String resultState) {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put(META_APPROVAL_ID, request.id());
        metadata.put(META_RUN_ID, request.runId());
        metadata.put(META_TOOL, request.toolName());
        metadata.put(META_ARGUMENT_HASH, request.argumentHash());
        metadata.put(META_STATUS, request.status().name());
        metadata.put(META_SOURCES, summarizeSources(request.taintSources()));
        metadata.put(META_RESULT_STATE, resultState);
        return metadata;
    }

    private void audit(String eventType, AuditOutcome outcome, String actor, String sessionId,
                       String target, Map<String, String> metadata) {
        if (auditService != null) {
            auditService.recordBestEffort(eventType, outcome, actor, sessionId, target, metadata);
        }
    }

    private List<TaintSource> currentSources() {
        TaintState state = TaintContext.current();
        return state == null ? List.of() : state.sources();
    }

    private static String currentRunId() {
        String runId = TaintContext.currentRunId();
        return runId == null || runId.isBlank() ? UNKNOWN_RUN_ID : runId;
    }

    private String argumentSummary(String arguments) {
        String raw = arguments == null || arguments.isBlank() ? EMPTY_ARGUMENTS : arguments.strip();
        return truncate(redact(raw));
    }

    private String summarizeSources(List<TaintSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return "";
        }
        StringBuilder summary = new StringBuilder();
        for (TaintSource source : sources) {
            if (!summary.isEmpty()) {
                summary.append("; ");
            }
            summary.append(source.kind()).append(':').append(source.toolName());
            if (source.reference() != null && !source.reference().isBlank()) {
                summary.append('@').append(source.reference());
            }
        }
        return truncate(redact(summary.toString()));
    }

    private String redact(String value) {
        if (credentialLeakGuard == null) {
            return value;
        }
        return credentialLeakGuard.redact(value);
    }

    private static String safeLog(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\r', '_').replace('\n', '_');
    }

    private static String truncate(String value) {
        return value.length() <= MAX_SUMMARY_LENGTH
                ? value : value.substring(0, MAX_SUMMARY_LENGTH);
    }

    private static String blockedMessage(String toolName, String approvalId) {
        return "Freigabe erforderlich: Werkzeug '" + toolName + "' ist in einem tainted Lauf schreibend "
                + "und wurde nicht ausgefuehrt. Freigabe-ID: " + approvalId
                + ". Ein Operator muss die Anfrage freigeben; danach kann derselbe Aufruf wiederholt werden.";
    }

}
