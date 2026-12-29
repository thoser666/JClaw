package biz.brumm.domain.service;

import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.TaintTrackingProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.TaintSource;
import biz.brumm.domain.model.TaintSourceKind;
import biz.brumm.domain.model.ToolApprovalGateResult;
import biz.brumm.domain.model.ToolApprovalRequest;
import biz.brumm.domain.model.ToolApprovalStatus;
import biz.brumm.support.InMemoryToolApprovalStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ToolApprovalServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
    private static final String ARGS = "{\"cmd\":\"echo hi\"}";

    private MutableClock clock;
    private InMemoryToolApprovalStore store;
    private AuditService audit;
    private CredentialLeakGuard leakGuard;
    private TaintTracker tracker;
    private ToolApprovalService service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(NOW);
        store = new InMemoryToolApprovalStore();
        audit = mock(AuditService.class);
        leakGuard = new CredentialLeakGuard(new GuardrailProperties(true, List.of("SUPERSECRET"), List.of()), null);
        tracker = new TaintTracker(new TaintTrackingProperties(true, Duration.ofMinutes(5), List.of("customWrite")),
                leakGuard);
        service = new ToolApprovalService(store, tracker, audit, leakGuard, clock);
    }

    private static TaintState taintedState() {
        TaintState state = new TaintState();
        state.add(new TaintSource(TaintSourceKind.WEB, "web_fetch", NOW, "example.com"));
        return state;
    }

    private ToolApprovalGateResult authorizeInRun(String runId, String toolName, String arguments, boolean readOnly) {
        try (var _ = TaintContext.activate(taintedState(), runId)) {
            return service.authorize(toolName, arguments, readOnly);
        }
    }

    @Test
    void classifiesWriteReadOnlyAndUnknownToolsFailClosed() {
        assertThat(service.isWriteTool("runCommand", false)).isTrue();
        assertThat(service.isWriteTool("writeFile", false)).isTrue();
        assertThat(service.isWriteTool("apply_patch", false)).isTrue();
        assertThat(service.isWriteTool("create_goal", false)).isTrue();
        assertThat(service.isWriteTool("update_goal", false)).isTrue();
        assertThat(service.isWriteTool("customWrite", false)).isTrue();
        assertThat(service.isWriteTool("unknownTool", false)).isTrue();
        assertThat(service.isWriteTool("mcp_tool", false)).isTrue();
        assertThat(service.isWriteTool("readFile", false)).isFalse();
        assertThat(service.isWriteTool("listDirectory", false)).isFalse();
        assertThat(service.isWriteTool("glob", false)).isFalse();
        assertThat(service.isWriteTool("grep", false)).isFalse();
        assertThat(service.isWriteTool("calculate", false)).isFalse();
        assertThat(service.isWriteTool("getCurrentDateTime", false)).isFalse();
        assertThat(service.isWriteTool("web_fetch", false)).isFalse();
        assertThat(service.isWriteTool("web_search", false)).isFalse();
        assertThat(service.isWriteTool("server_read_only", true)).isFalse();
        assertThat(service.isWriteTool("customWrite", true)).isTrue();
        assertThat(service.isWriteTool(" ", false)).isTrue();
    }

    @Test
    void disabledOrUntaintedRunAllowsWriteToolWithoutRequest() {
        ToolApprovalService disabled = new ToolApprovalService(store, TaintTracker.disabled(), audit, leakGuard, clock);
        try (var _ = TaintContext.activate(taintedState(), "run-1")) {
            assertThat(disabled.authorize("runCommand", ARGS, false).allowed()).isTrue();
        }
        try (var _ = TaintContext.activate(new TaintState(), "run-2")) {
            assertThat(service.authorize("runCommand", ARGS, false).allowed()).isTrue();
        }

        assertThat(store.findByStatus(ToolApprovalStatus.PENDING)).isEmpty();
        verifyNoInteractions(audit);
    }

    @Test
    void taintedRunBlocksWriteToolAndPersistsPendingRequest() {
        ToolApprovalGateResult gate = authorizeInRun("run-1", "runCommand", ARGS, false);

        assertThat(gate.allowed()).isFalse();
        assertThat(gate.usedApproval()).isFalse();
        assertThat(gate.runId()).isEqualTo("run-1");
        assertThat(gate.toolName()).isEqualTo("runCommand");
        assertThat(gate.argumentHash()).hasSize(64).isEqualTo(service.argumentHash(ARGS));
        assertThat(gate.message()).contains("Freigabe erforderlich", "runCommand", gate.approvalId());
        ToolApprovalRequest request = store.findById(gate.approvalId()).orElseThrow();
        assertThat(request.status()).isEqualTo(ToolApprovalStatus.PENDING);
        assertThat(request.runId()).isEqualTo("run-1");
        assertThat(request.toolName()).isEqualTo("runCommand");
        assertThat(request.argumentHash()).isEqualTo(service.argumentHash(ARGS));
        assertThat(request.argumentSummary()).isEqualTo(ARGS);
        assertThat(request.createdAt()).isEqualTo(NOW);
        assertThat(request.expiresAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(request.taintSources()).singleElement()
                .satisfies(source -> assertThat(source.reference()).isEqualTo("example.com"));
        verify(audit).recordBestEffort(eq(AuditEventTypes.TAINT_APPROVAL_REQUESTED), eq(AuditOutcome.BLOCKED),
                eq("agent"), eq("run-1"), eq("runCommand"), anyMap());
        verify(audit).recordBestEffort(eq(AuditEventTypes.TAINT_TOOL_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq("agent"), eq("run-1"), eq("runCommand"), anyMap());
    }

    @Test
    void readOnlyToolRunsWithoutApprovalAndSameCallReusesPendingRequest() {
        ToolApprovalGateResult readOnly = authorizeInRun("run-1", "readFile", ARGS, false);
        assertThat(readOnly.allowed()).isTrue();
        assertThat(readOnly.usedApproval()).isFalse();

        ToolApprovalGateResult first = authorizeInRun("run-1", "runCommand", ARGS, false);
        ToolApprovalGateResult second = authorizeInRun("run-1", "runCommand", ARGS, false);

        assertThat(first.allowed()).isFalse();
        assertThat(second.allowed()).isFalse();
        assertThat(second.approvalId()).isEqualTo(first.approvalId());
        assertThat(store.findByStatus(ToolApprovalStatus.PENDING)).hasSize(1);
        verify(audit, times(1)).recordBestEffort(eq(AuditEventTypes.TAINT_APPROVAL_REQUESTED),
                eq(AuditOutcome.BLOCKED), eq("agent"), eq("run-1"), eq("runCommand"), anyMap());
        verify(audit, times(2)).recordBestEffort(eq(AuditEventTypes.TAINT_TOOL_BLOCKED),
                eq(AuditOutcome.BLOCKED), eq("agent"), eq("run-1"), eq("runCommand"), anyMap());
    }

    @Test
    void approvedRequestAllowsExactlyOneMatchingExecution() {
        ToolApprovalGateResult blocked = authorizeInRun("run-1", "runCommand", ARGS, false);
        String id = blocked.approvalId();

        ToolApprovalRequest approved = service.approve(id, "token:op");
        assertThat(approved.status()).isEqualTo(ToolApprovalStatus.APPROVED);
        assertThat(approved.decidedBy()).isEqualTo("token:op");
        assertThat(approved.decidedAt()).isEqualTo(NOW);
        verify(audit).recordBestEffort(eq(AuditEventTypes.TAINT_APPROVAL_GRANTED), eq(AuditOutcome.ALLOWED),
                eq("token:op"), eq("run-1"), eq("runCommand"), anyMap());

        ToolApprovalGateResult allowed = authorizeInRun("run-1", "runCommand", ARGS, false);
        assertThat(allowed.allowed()).isTrue();
        assertThat(allowed.usedApproval()).isTrue();
        assertThat(allowed.approvalId()).isEqualTo(id);
        assertThat(store.findById(id).orElseThrow().status()).isEqualTo(ToolApprovalStatus.USED);
        assertThat(store.findById(id).orElseThrow().usedAt()).isEqualTo(NOW);
        service.recordExecution(allowed, true);
        verify(audit).recordBestEffort(eq(AuditEventTypes.TAINT_TOOL_EXECUTED), eq(AuditOutcome.ALLOWED),
                eq("agent"), eq("run-1"), eq("runCommand"), anyMap());

        ToolApprovalGateResult reused = authorizeInRun("run-1", "runCommand", ARGS, false);
        assertThat(reused.allowed()).isFalse();
        assertThat(reused.approvalId()).isNotEqualTo(id);
        assertThat(store.findByStatus(ToolApprovalStatus.PENDING)).hasSize(1);
    }

    @Test
    void wrongBindingAndRejectedRequestAreBlockedFailClosed() {
        String id = authorizeInRun("run-1", "runCommand", ARGS, false).approvalId();
        service.approve(id, "token:op");

        assertThat(authorizeInRun("run-2", "runCommand", ARGS, false).allowed()).isFalse();
        assertThat(authorizeInRun("run-1", "writeFile", ARGS, false).allowed()).isFalse();
        assertThat(authorizeInRun("run-1", "runCommand", "{\"cmd\":\"other\"}", false).allowed()).isFalse();
        assertThat(store.findById(id).orElseThrow().status()).isEqualTo(ToolApprovalStatus.APPROVED);

        String otherId = authorizeInRun("run-3", "runCommand", ARGS, false).approvalId();
        ToolApprovalRequest rejected = service.reject(otherId, "token:op");
        assertThat(rejected.status()).isEqualTo(ToolApprovalStatus.REJECTED);
        assertThat(rejected.decidedBy()).isEqualTo("token:op");
        verify(audit).recordBestEffort(eq(AuditEventTypes.TAINT_APPROVAL_REJECTED), eq(AuditOutcome.BLOCKED),
                eq("token:op"), eq("run-3"), eq("runCommand"), anyMap());

        ToolApprovalGateResult afterReject = authorizeInRun("run-3", "runCommand", ARGS, false);
        assertThat(afterReject.allowed()).isFalse();
        assertThat(afterReject.approvalId()).isNotEqualTo(otherId);
    }

    @Test
    void expiredRequestsAreBlockedAndAudited() {
        String pendingId = authorizeInRun("run-1", "runCommand", ARGS, false).approvalId();
        clock.advance(Duration.ofMinutes(6));

        ToolApprovalGateResult afterExpiry = authorizeInRun("run-1", "runCommand", ARGS, false);
        assertThat(afterExpiry.allowed()).isFalse();
        assertThat(store.findById(pendingId).orElseThrow().status()).isEqualTo(ToolApprovalStatus.EXPIRED);
        verify(audit).recordBestEffort(eq(AuditEventTypes.TAINT_APPROVAL_EXPIRED), eq(AuditOutcome.BLOCKED),
                eq("system"), eq("run-1"), eq("runCommand"), anyMap());

        String expiredPendingId = authorizeInRun("run-2", "runCommand", ARGS, false).approvalId();
        clock.advance(Duration.ofMinutes(6));
        assertThatThrownBy(() -> service.approve(expiredPendingId, "token:op"))
                .isInstanceOf(ToolApprovalException.class)
                .hasMessageContaining("abgelaufen");
        assertThat(store.findById(expiredPendingId).orElseThrow().status())
                .isEqualTo(ToolApprovalStatus.EXPIRED);

        String approvedId = authorizeInRun("run-3", "runCommand", ARGS, false).approvalId();
        service.approve(approvedId, "token:op");
        clock.advance(Duration.ofMinutes(6));
        assertThat(authorizeInRun("run-3", "runCommand", ARGS, false).allowed()).isFalse();
        assertThat(store.findById(approvedId).orElseThrow().status()).isEqualTo(ToolApprovalStatus.EXPIRED);
    }

    @Test
    void pendingListHidesExpiredRequestsAndUnknownOrDecidedRequestsConflict() {
        String id = authorizeInRun("run-1", "runCommand", ARGS, false).approvalId();
        assertThat(service.pending()).hasSize(1);
        clock.advance(Duration.ofMinutes(6));
        assertThat(service.pending()).isEmpty();
        assertThat(service.findById(id).orElseThrow().status()).isEqualTo(ToolApprovalStatus.EXPIRED);

        assertThatThrownBy(() -> service.approve("missing", "token:op"))
                .isInstanceOfSatisfying(ToolApprovalException.class,
                        ex -> assertThat(ex.isNotFound()).isTrue());
        String rejectedId = authorizeInRun("run-2", "runCommand", ARGS, false).approvalId();
        service.reject(rejectedId, "token:op");
        assertThatThrownBy(() -> service.approve(rejectedId, "token:op"))
                .isInstanceOfSatisfying(ToolApprovalException.class,
                        ex -> assertThat(ex.isNotFound()).isFalse());
    }

    @Test
    @SuppressWarnings("unchecked")
    void argumentSummaryAndAuditMetadataAreRedactedAndBounded() {
        String arguments = "{\"token\":\"SUPERSECRET\",\"pad\":\"" + "x".repeat(300) + "\"}";
        ToolApprovalGateResult gate = authorizeInRun("run-1", "runCommand", arguments, false);

        ToolApprovalRequest request = store.findById(gate.approvalId()).orElseThrow();
        assertThat(request.argumentSummary()).doesNotContain("SUPERSECRET")
                .contains("[REDACTED]")
                .hasSize(ToolApprovalService.MAX_SUMMARY_LENGTH);

        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(audit).recordBestEffort(eq(AuditEventTypes.TAINT_APPROVAL_REQUESTED), eq(AuditOutcome.BLOCKED),
                eq("agent"), eq("run-1"), eq("runCommand"), metadata.capture());
        Map<String, String> values = metadata.getValue();
        assertThat(values).containsEntry("runId", "run-1")
                .containsEntry("tool", "runCommand")
                .containsEntry("argumentHash", service.argumentHash(arguments))
                .containsEntry("status", "PENDING")
                .containsEntry("resultState", "pending");
        assertThat(values.values()).noneMatch(value -> value.contains("SUPERSECRET"));
        assertThat(values).doesNotContainKeys("arguments", "args", "content");
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
