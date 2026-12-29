package biz.brumm.domain.service;

import biz.brumm.config.McpConsentProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.McpConsentOverview;
import biz.brumm.domain.model.McpConsentStatus;
import biz.brumm.domain.model.McpServerConsent;
import biz.brumm.domain.model.McpServerConsentView;
import biz.brumm.domain.model.McpServerInfo;
import biz.brumm.domain.model.McpToolConsent;
import biz.brumm.domain.model.McpToolConsentView;
import biz.brumm.domain.model.McpToolInfo;
import biz.brumm.domain.port.out.McpConsentStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Explizite Betreiber-Freigabe fuer MCP-Server und -Tools (Issue #66).
 *
 * <p>Neue Server und Tools starten {@code PENDING} und bleiben ueber Neustarts erhalten.
 * Nur {@code APPROVED}-Tools duerfen im Schema erscheinen und ausgefuehrt werden; ein
 * {@code REJECTED}-Server blockiert alle seine Tools. Autoritative Quelle ist der Store,
 * der bei jeder Pruefung gelesen wird (Widerruf wirkt sofort).</p>
 */
@Service
public class McpConsentService {

    private static final Logger log = LoggerFactory.getLogger(McpConsentService.class);

    private static final String AGENT_ACTOR = "agent";
    private static final String AUTO_APPROVED_BY = "config:auto-approve";
    private static final String TARGET_TYPE = "targetType";
    private static final String META_SERVER = "server";
    private static final String META_TOOL = "tool";
    private static final String META_STATUS = "status";
    private static final String META_REASON = "reason";
    private static final String META_TOOLS = "tools";
    private static final String REASON_SERVER_REJECTED = "server_rejected";
    private static final String REASON_TOOL_NOT_APPROVED = "tool_not_approved";

    private final McpConsentStore store;
    private final McpConsentProperties properties;
    private final AuditService auditService;
    private final Clock clock;
    private final Map<String, McpServerInfo> servers = new ConcurrentHashMap<>();
    private final Map<String, McpToolInfo> tools = new ConcurrentHashMap<>();

    @Autowired
    public McpConsentService(McpConsentStore store, McpConsentProperties properties,
                             AuditService auditService, Clock clock) {
        this.store = store;
        this.properties = properties == null ? McpConsentProperties.defaults() : properties;
        this.auditService = auditService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public boolean isRequired() {
        return properties.isRequired();
    }

    /**
     * Registriert die beim Start entdeckten Server/Tools und legt fuer neue Eintraege
     * {@code PENDING} an (oder {@code APPROVED}, wenn der Server in
     * {@code auto-approve-servers} steht). Bestehende Entscheidungen bleiben unveraendert.
     */
    public synchronized void registerDiscovered(List<McpServerInfo> discoveredServers,
                                                List<McpToolInfo> discoveredTools) {
        List<McpServerInfo> serverList = discoveredServers == null ? List.of() : discoveredServers;
        List<McpToolInfo> toolList = discoveredTools == null ? List.of() : discoveredTools;
        for (McpServerInfo server : serverList) {
            if (isValidId(server.serverId())) {
                servers.put(server.serverId(), server);
                ensureServer(server.serverId());
            }
        }
        for (McpToolInfo tool : toolList) {
            if (!isValidId(tool.toolName()) || !isValidId(tool.serverId())) {
                continue;
            }
            servers.putIfAbsent(tool.serverId(),
                    new McpServerInfo(tool.serverId(), tool.serverName() == null ? tool.serverId() : tool.serverName()));
            tools.put(tool.toolName(), tool);
            ensureServer(tool.serverId());
            ensureTool(tool);
        }
    }

    /** Nur ein Tool mit Status APPROVED auf einem nicht abgelehnten Server darf laufen. */
    public boolean isApproved(String toolName) {
        if (!isRequired()) {
            return true;
        }
        Optional<McpToolConsent> tool = store.findTool(toolName);
        if (tool.isEmpty() || tool.get().status() != McpConsentStatus.APPROVED) {
            return false;
        }
        Optional<McpServerConsent> server = store.findServer(tool.get().serverId());
        return server.isPresent() && server.get().status() != McpConsentStatus.REJECTED;
    }

    /**
     * Prueft die Freigabe unmittelbar vor der Ausfuehrung. Blockierte Aufrufe werden als
     * {@code mcp.consent.blocked} ohne Argumente, Umgebungsvariablen oder Secrets auditiert.
     */
    public boolean authorizeExecution(String toolName) {
        if (isApproved(toolName)) {
            return true;
        }
        auditBlocked(toolName);
        log.warn("MCP-Tool '{}' ist nicht freigegeben; Aufruf fail-closed blockiert.", toolName);
        return false;
    }

    public String blockedMessage(String toolName) {
        return "MCP-Tool '" + toolName + "' ist nicht freigegeben (Betreiber-Freigabe fehlt). "
                + "Der Aufruf wurde nicht ausgefuehrt.";
    }

    public McpConsentOverview overview() {
        List<McpServerConsentView> serverViews = servers.values().stream()
                .sorted(Comparator.comparing(McpServerInfo::serverId))
                .map(info -> toServerView(info, store.findServer(info.serverId()).orElse(null)))
                .toList();
        List<McpToolConsentView> toolViews = tools.values().stream()
                .sorted(Comparator.comparing(McpToolInfo::toolName))
                .map(info -> toToolView(info, store.findTool(info.toolName()).orElse(null)))
                .toList();
        return new McpConsentOverview(isRequired(), serverViews, toolViews);
    }

    /** Gibt einen ganzen Server frei oder lehnt ihn ab; alle bekannten Tools folgen der Entscheidung. */
    public Optional<McpServerConsentView> decideServer(String serverId, McpConsentStatus decision, String actor) {
        McpConsentStatus target = requireDecision(decision);
        McpServerInfo info = servers.get(serverId);
        if (info == null) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        String effectiveActor = normalizeActor(actor);
        McpServerConsent saved = saveServer(serverId, target, now, effectiveActor);
        long count = tools.values().stream()
                .filter(tool -> serverId.equals(tool.serverId()))
                .map(tool -> store.saveTool(new McpToolConsent(tool.toolName(), serverId, target, now, effectiveActor)))
                .count();
        auditDecision(target, effectiveActor, serverId, Map.of(
                TARGET_TYPE, "server", META_SERVER, serverId, META_STATUS, target.name(),
                META_TOOLS, String.valueOf(count)));
        return Optional.of(toServerView(info, saved));
    }

    /** Gibt ein einzelnes Tool frei oder lehnt es ab. */
    public Optional<McpToolConsentView> decideTool(String toolName, McpConsentStatus decision, String actor) {
        McpConsentStatus target = requireDecision(decision);
        McpToolInfo info = tools.get(toolName);
        if (info == null) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        String effectiveActor = normalizeActor(actor);
        McpToolConsent saved = store.saveTool(
                new McpToolConsent(toolName, info.serverId(), target, now, effectiveActor));
        auditDecision(target, effectiveActor, toolName, Map.of(
                TARGET_TYPE, "tool", META_SERVER, info.serverId(), META_TOOL, toolName,
                META_STATUS, target.name()));
        return Optional.of(toToolView(info, saved));
    }

    private void ensureServer(String serverId) {
        Optional<McpServerConsent> existing = store.findServer(serverId);
        boolean autoApprove = properties.autoApproves(serverId);
        if (existing.isEmpty()) {
            saveServer(serverId, autoApprove ? McpConsentStatus.APPROVED : McpConsentStatus.PENDING,
                    autoApprove ? clock.instant() : null, autoApprove ? AUTO_APPROVED_BY : null);
            return;
        }
        if (autoApprove && existing.get().status() == McpConsentStatus.PENDING) {
            saveServer(serverId, McpConsentStatus.APPROVED, clock.instant(), AUTO_APPROVED_BY);
        }
    }

    private void ensureTool(McpToolInfo tool) {
        Optional<McpToolConsent> existing = store.findTool(tool.toolName());
        boolean autoApprove = properties.autoApproves(tool.serverId()) && !serverRejected(tool.serverId());
        if (existing.isEmpty()) {
            store.saveTool(new McpToolConsent(tool.toolName(), tool.serverId(),
                    autoApprove ? McpConsentStatus.APPROVED : McpConsentStatus.PENDING,
                    autoApprove ? clock.instant() : null, autoApprove ? AUTO_APPROVED_BY : null));
            return;
        }
        if (autoApprove && existing.get().status() == McpConsentStatus.PENDING) {
            store.saveTool(new McpToolConsent(tool.toolName(), tool.serverId(), McpConsentStatus.APPROVED,
                    clock.instant(), AUTO_APPROVED_BY));
        }
    }

    private boolean serverRejected(String serverId) {
        return store.findServer(serverId)
                .map(server -> server.status() == McpConsentStatus.REJECTED)
                .orElse(false);
    }

    private McpServerConsent saveServer(String serverId, McpConsentStatus status, Instant decidedAt,
                                        String decidedBy) {
        return store.saveServer(new McpServerConsent(serverId, status, decidedAt, decidedBy));
    }

    private void auditDecision(McpConsentStatus target, String actor, String targetId,
                               Map<String, String> metadata) {
        if (auditService == null) {
            return;
        }
        String eventType = target == McpConsentStatus.APPROVED
                ? AuditEventTypes.MCP_CONSENT_GRANTED : AuditEventTypes.MCP_CONSENT_REVOKED;
        AuditOutcome outcome = target == McpConsentStatus.APPROVED ? AuditOutcome.ALLOWED : AuditOutcome.BLOCKED;
        auditService.recordBestEffort(eventType, outcome, actor, null, targetId, metadata);
    }

    private void auditBlocked(String toolName) {
        if (auditService == null) {
            return;
        }
        Optional<McpToolConsent> tool = store.findTool(toolName);
        String serverId = tool.map(McpToolConsent::serverId)
                .orElseGet(() -> Optional.ofNullable(tools.get(toolName))
                        .map(McpToolInfo::serverId).orElse(""));
        String status = tool.map(entry -> entry.status().name()).orElse(McpConsentStatus.PENDING.name());
        boolean rejectedServer = serverRejected(serverId);
        String reason = rejectedServer ? REASON_SERVER_REJECTED : REASON_TOOL_NOT_APPROVED;
        auditService.recordBestEffort(AuditEventTypes.MCP_CONSENT_BLOCKED, AuditOutcome.BLOCKED,
                AGENT_ACTOR, null, toolName, Map.of(
                        META_SERVER, serverId, META_TOOL, toolName, META_STATUS, status, META_REASON, reason));
    }

    private static McpConsentStatus requireDecision(McpConsentStatus decision) {
        if (decision == null || decision == McpConsentStatus.PENDING) {
            throw new IllegalArgumentException("MCP-Freigabe erfordert APPROVED oder REJECTED.");
        }
        return decision;
    }

    private static String normalizeActor(String actor) {
        return actor == null || actor.isBlank() ? AuditService.SYSTEM_ACTOR : actor;
    }

    private static boolean isValidId(String value) {
        return value != null && !value.isBlank();
    }

    private static McpServerConsentView toServerView(McpServerInfo info, McpServerConsent consent) {
        McpConsentStatus status = consent == null ? McpConsentStatus.PENDING : consent.status();
        Instant decidedAt = consent == null ? null : consent.decidedAt();
        String decidedBy = consent == null ? null : consent.decidedBy();
        return new McpServerConsentView(info.serverId(), info.serverName(), status, decidedAt, decidedBy);
    }

    private static McpToolConsentView toToolView(McpToolInfo info, McpToolConsent consent) {
        McpConsentStatus status = consent == null ? McpConsentStatus.PENDING : consent.status();
        Instant decidedAt = consent == null ? null : consent.decidedAt();
        String decidedBy = consent == null ? null : consent.decidedBy();
        return new McpToolConsentView(info.serverId(), info.toolName(), info.rawToolName(), info.description(),
                info.readOnlyHint(), status, decidedAt, decidedBy);
    }
}
