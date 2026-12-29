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
import biz.brumm.support.InMemoryMcpConsentStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class McpConsentServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
    private static final String MATH = "math";
    private static final String ADD = "math-server_add";
    private static final String READ = "math-server_read";

    private InMemoryMcpConsentStore store;
    private AuditService audit;
    private McpConsentService service;

    @BeforeEach
    void setUp() {
        store = new InMemoryMcpConsentStore();
        audit = mock(AuditService.class);
        service = new McpConsentService(store, McpConsentProperties.defaults(), audit,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static List<McpServerInfo> servers() {
        return List.of(new McpServerInfo(MATH, "math-server"));
    }

    private static List<McpToolInfo> tools() {
        return List.of(
                new McpToolInfo(MATH, "math-server", ADD, "add", "Adds two numbers", false),
                new McpToolInfo(MATH, "math-server", READ, "read", "Reads values", true));
    }

    @Test
    void newServerAndToolsStartPendingAndSurviveRepeatedDiscovery() {
        service.registerDiscovered(servers(), tools());

        McpConsentOverview overview = service.overview();
        assertThat(overview.required()).isTrue();
        assertThat(overview.servers()).singleElement().satisfies(view -> {
            assertThat(view.serverId()).isEqualTo(MATH);
            assertThat(view.serverName()).isEqualTo("math-server");
            assertThat(view.status()).isEqualTo(McpConsentStatus.PENDING);
            assertThat(view.decidedAt()).isNull();
            assertThat(view.decidedBy()).isNull();
        });
        assertThat(overview.tools()).extracting(McpToolConsentView::toolName).containsExactly(ADD, READ);
        assertThat(overview.tools()).allSatisfy(view -> assertThat(view.status()).isEqualTo(McpConsentStatus.PENDING));
        assertThat(store.findServer(MATH).orElseThrow().status()).isEqualTo(McpConsentStatus.PENDING);
        assertThat(store.findTool(ADD).orElseThrow().status()).isEqualTo(McpConsentStatus.PENDING);
        assertThat(service.isApproved(ADD)).isFalse();

        service.decideTool(ADD, McpConsentStatus.APPROVED, "token:op");
        service.registerDiscovered(servers(), tools());

        assertThat(store.findTool(ADD).orElseThrow().status()).isEqualTo(McpConsentStatus.APPROVED);
        assertThat(store.findTool(READ).orElseThrow().status()).isEqualTo(McpConsentStatus.PENDING);
    }

    @Test
    void approvingOneToolAllowsOnlyThatTool() {
        service.registerDiscovered(servers(), tools());

        Optional<McpToolConsentView> result = service.decideTool(ADD, McpConsentStatus.APPROVED, "token:op");

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().status()).isEqualTo(McpConsentStatus.APPROVED);
        assertThat(result.orElseThrow().decidedBy()).isEqualTo("token:op");
        assertThat(result.orElseThrow().decidedAt()).isEqualTo(NOW);
        assertThat(result.orElseThrow().description()).isEqualTo("Adds two numbers");
        assertThat(result.orElseThrow().rawToolName()).isEqualTo("add");
        assertThat(service.isApproved(ADD)).isTrue();
        assertThat(service.isApproved(READ)).isFalse();
        assertThat(service.authorizeExecution(ADD)).isTrue();
        assertThat(service.authorizeExecution(READ)).isFalse();
        assertThat(service.blockedMessage(READ)).contains(READ, "nicht freigegeben");

        verify(audit).recordBestEffort(AuditEventTypes.MCP_CONSENT_GRANTED, AuditOutcome.ALLOWED,
                "token:op", null, ADD, Map.of("targetType", "tool", "server", MATH, "tool", ADD,
                        "status", "APPROVED"));
        ArgumentCaptor<Map<String, String>> metadata = metadataCaptor();
        verify(audit).recordBestEffort(eq(AuditEventTypes.MCP_CONSENT_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq("agent"), isNull(), eq(READ), metadata.capture());
        assertThat(metadata.getValue())
                .containsEntry("server", MATH)
                .containsEntry("tool", READ)
                .containsEntry("status", "PENDING")
                .containsEntry("reason", "tool_not_approved");
    }

    @Test
    void approvingServerApprovesExistingToolsButNewToolsStartPendingAgain() {
        service.registerDiscovered(servers(), tools());

        Optional<McpServerConsentView> result = service.decideServer(MATH, McpConsentStatus.APPROVED, "token:op");

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().status()).isEqualTo(McpConsentStatus.APPROVED);
        assertThat(store.findTool(ADD).orElseThrow().status()).isEqualTo(McpConsentStatus.APPROVED);
        assertThat(store.findTool(READ).orElseThrow().status()).isEqualTo(McpConsentStatus.APPROVED);
        assertThat(service.isApproved(ADD)).isTrue();
        assertThat(service.isApproved(READ)).isTrue();
        verify(audit).recordBestEffort(AuditEventTypes.MCP_CONSENT_GRANTED, AuditOutcome.ALLOWED,
                "token:op", null, MATH, Map.of("targetType", "server", "server", MATH,
                        "status", "APPROVED", "tools", "2"));

        service.registerDiscovered(servers(), List.of(
                new McpToolInfo(MATH, "math-server", "math-server_new", "new", "Neu", false)));

        assertThat(store.findTool("math-server_new").orElseThrow().status()).isEqualTo(McpConsentStatus.PENDING);
        assertThat(service.isApproved("math-server_new")).isFalse();
    }

    @Test
    void serverRejectionRevokesAllToolsAndBlocksEvenReapprovedTools() {
        service.registerDiscovered(servers(), tools());
        service.decideServer(MATH, McpConsentStatus.APPROVED, "token:op");

        Optional<McpServerConsentView> revoked = service.decideServer(MATH, McpConsentStatus.REJECTED, "token:op");

        assertThat(revoked).isPresent();
        assertThat(revoked.orElseThrow().status()).isEqualTo(McpConsentStatus.REJECTED);
        assertThat(store.findTool(ADD).orElseThrow().status()).isEqualTo(McpConsentStatus.REJECTED);
        assertThat(store.findTool(READ).orElseThrow().status()).isEqualTo(McpConsentStatus.REJECTED);
        assertThat(service.isApproved(ADD)).isFalse();
        assertThat(service.authorizeExecution(ADD)).isFalse();
        verify(audit).recordBestEffort(AuditEventTypes.MCP_CONSENT_REVOKED, AuditOutcome.BLOCKED,
                "token:op", null, MATH, Map.of("targetType", "server", "server", MATH,
                        "status", "REJECTED", "tools", "2"));

        service.decideTool(ADD, McpConsentStatus.APPROVED, "token:op");

        assertThat(store.findTool(ADD).orElseThrow().status()).isEqualTo(McpConsentStatus.APPROVED);
        assertThat(service.isApproved(ADD)).isFalse();
        service.authorizeExecution(ADD);
        ArgumentCaptor<Map<String, String>> metadata = metadataCaptor();
        verify(audit, org.mockito.Mockito.times(2)).recordBestEffort(eq(AuditEventTypes.MCP_CONSENT_BLOCKED),
                eq(AuditOutcome.BLOCKED), eq("agent"), isNull(), eq(ADD), metadata.capture());
        assertThat(metadata.getAllValues().get(1)).containsEntry("reason", "server_rejected");

        service.decideServer(MATH, McpConsentStatus.APPROVED, "token:op");
        assertThat(service.isApproved(ADD)).isTrue();
    }

    @Test
    void pendingAndRejectedStatusesSurviveRestartWithoutAutoApproval() {
        service.registerDiscovered(servers(), List.of(
                new McpToolInfo(MATH, "math-server", ADD, "add", "Adds", false),
                new McpToolInfo(MATH, "math-server", READ, "read", "Reads", true)));
        service.decideTool(ADD, McpConsentStatus.APPROVED, "token:op");
        service.decideTool(READ, McpConsentStatus.REJECTED, "token:op");
        service.registerDiscovered(servers(), List.of(
                new McpToolInfo(MATH, "math-server", "math-server_pending", "pending", "Offen", false)));

        McpConsentService restarted = new McpConsentService(store, McpConsentProperties.defaults(), null,
                Clock.fixed(NOW.plusSeconds(60), ZoneOffset.UTC));
        restarted.registerDiscovered(servers(), List.of(
                new McpToolInfo(MATH, "math-server", ADD, "add", "Adds", false),
                new McpToolInfo(MATH, "math-server", READ, "read", "Reads", true),
                new McpToolInfo(MATH, "math-server", "math-server_pending", "pending", "Offen", false)));

        assertThat(store.findServer(MATH).orElseThrow().status()).isEqualTo(McpConsentStatus.PENDING);
        assertThat(restarted.isApproved(ADD)).isTrue();
        assertThat(restarted.isApproved(READ)).isFalse();
        assertThat(store.findTool(READ).orElseThrow().status()).isEqualTo(McpConsentStatus.REJECTED);
        assertThat(store.findTool("math-server_pending").orElseThrow().status())
                .isEqualTo(McpConsentStatus.PENDING);
    }

    @Test
    void autoApproveServersApproveNewEntriesButNeverOverrideExplicitRejection() {
        service.registerDiscovered(servers(), tools());
        McpConsentProperties auto = new McpConsentProperties(true, List.of(MATH));
        McpConsentService automatic = new McpConsentService(store, auto, audit,
                Clock.fixed(NOW, ZoneOffset.UTC));

        automatic.registerDiscovered(servers(), tools());

        assertThat(store.findServer(MATH).orElseThrow().status()).isEqualTo(McpConsentStatus.APPROVED);
        assertThat(store.findServer(MATH).orElseThrow().decidedBy()).isEqualTo("config:auto-approve");
        assertThat(automatic.isApproved(ADD)).isTrue();
        assertThat(automatic.isApproved(READ)).isTrue();

        automatic.decideServer(MATH, McpConsentStatus.REJECTED, "token:op");
        automatic.registerDiscovered(servers(), List.of(
                new McpToolInfo(MATH, "math-server", "math-server_new", "new", "Neu", false)));

        assertThat(store.findServer(MATH).orElseThrow().status()).isEqualTo(McpConsentStatus.REJECTED);
        assertThat(store.findTool("math-server_new").orElseThrow().status()).isEqualTo(McpConsentStatus.PENDING);
        assertThat(automatic.isApproved(ADD)).isFalse();
    }

    @Test
    void disabledConsentRestoresLegacyBehaviorWithoutBlockedAudit() {
        McpConsentService disabled = new McpConsentService(store,
                new McpConsentProperties(false, List.of()), audit, Clock.fixed(NOW, ZoneOffset.UTC));
        disabled.registerDiscovered(servers(), tools());

        assertThat(disabled.isRequired()).isFalse();
        assertThat(disabled.overview().required()).isFalse();
        assertThat(disabled.isApproved(ADD)).isTrue();
        assertThat(disabled.authorizeExecution(ADD)).isTrue();
        assertThat(disabled.authorizeExecution("unbekannt")).isTrue();

        verifyNoInteractions(audit);
    }

    @Test
    void decisionsRejectPendingAndUnknownTargets() {
        service.registerDiscovered(servers(), tools());

        assertThat(service.decideServer("unknown", McpConsentStatus.APPROVED, "op")).isEmpty();
        assertThat(service.decideTool("unknown", McpConsentStatus.APPROVED, "op")).isEmpty();
        assertThatThrownBy(() -> service.decideServer(MATH, McpConsentStatus.PENDING, "op"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("APPROVED oder REJECTED");
        assertThatThrownBy(() -> service.decideTool(ADD, null, "op"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(audit, never()).recordBestEffort(any(), any(), any(), any(), any(), any());
    }

    @Test
    void blankActorFallsBackToSystemAndInvalidDiscoveryIsIgnored() {
        service.registerDiscovered(List.of(new McpServerInfo(" ", "leer")), List.of(
                new McpToolInfo("server-only", "Server Only", "server-only_tool", "tool", "Beschreibung", false),
                new McpToolInfo(" ", "leer", "ungueltig", "x", null, false)));
        service.registerDiscovered(null, null);

        assertThat(service.overview().servers()).singleElement().satisfies(view -> {
            assertThat(view.serverId()).isEqualTo("server-only");
            assertThat(view.serverName()).isEqualTo("Server Only");
            assertThat(view.status()).isEqualTo(McpConsentStatus.PENDING);
        });
        service.decideTool("server-only_tool", McpConsentStatus.APPROVED, "  ");
        assertThat(store.findTool("server-only_tool").orElseThrow().decidedBy()).isEqualTo("system");
        assertThat(store.findTool("ungueltig")).isEmpty();
    }

    @Test
    void approvingToolWithoutServerRecordIsFailClosed() {
        store.saveTool(new McpToolConsent(ADD, MATH, McpConsentStatus.APPROVED, NOW, "op"));

        assertThat(service.isApproved(ADD)).isFalse();
        assertThat(service.authorizeExecution(ADD)).isFalse();
        assertThat(store.findAllServers()).isEmpty();
        assertThat(store.findAllTools()).extracting(McpToolConsent::toolName).containsExactly(ADD);
    }

    private static ArgumentCaptor<Map<String, String>> metadataCaptor() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> captor = ArgumentCaptor.forClass(Map.class);
        return captor;
    }
}
