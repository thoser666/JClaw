package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.GuardrailProperties;
import biz.brumm.config.TaintTrackingProperties;
import biz.brumm.domain.model.CallerContext;
import biz.brumm.domain.model.RunBudget;
import biz.brumm.domain.model.TaintSource;
import biz.brumm.domain.model.TaintSourceKind;
import biz.brumm.domain.model.ToolApprovalRequest;
import biz.brumm.domain.model.ToolApprovalStatus;
import biz.brumm.domain.port.out.AgentTool;
import biz.brumm.domain.port.out.TelemetryPort;
import biz.brumm.domain.service.CallerContextHolder;
import biz.brumm.domain.service.CredentialLeakGuard;
import biz.brumm.domain.service.RunBudgetContext;
import biz.brumm.domain.service.RunBudgetExceededException;
import biz.brumm.domain.service.TaintContext;
import biz.brumm.domain.service.TaintState;
import biz.brumm.domain.service.TaintTracker;
import biz.brumm.domain.service.ToolApprovalService;
import biz.brumm.support.InMemoryToolApprovalStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaintGateToolCallbackTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
    private static final String RUN_ID = "run-1";
    private static final String ARGUMENTS = "{\"cmd\":\"echo hi\"}";

    private InMemoryToolApprovalStore store;
    private ToolApprovalService approvalService;

    @BeforeEach
    void setUp() {
        store = new InMemoryToolApprovalStore();
        TaintTracker tracker = new TaintTracker(new TaintTrackingProperties(true, Duration.ofMinutes(5), null));
        CredentialLeakGuard leakGuard = new CredentialLeakGuard(
                new GuardrailProperties(false, java.util.List.of(), java.util.List.of()), null);
        approvalService = new ToolApprovalService(store, tracker, null, leakGuard,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static TaintState taintedState() {
        TaintState state = new TaintState();
        state.add(new TaintSource(TaintSourceKind.WEB, "web_fetch", NOW, "example.com"));
        return state;
    }

    private ToolCallback gatedCallback(AgentTool tool, boolean readOnlyHint) {
        return new BudgetedToolCallback(ToolCallbacks.from(tool)[0], TelemetryPort.noop(),
                approvalService, readOnlyHint);
    }

    @Test
    void writeToolIsBlockedUntilApprovedAndApprovalIsSingleUse() {
        CommandTool tool = new CommandTool();
        ToolCallback callback = gatedCallback(tool, false);

        try (var _ = TaintContext.activate(taintedState(), RUN_ID)) {
            String blocked = callback.call(ARGUMENTS);
            assertThat(blocked).contains("Freigabe erforderlich", "runCommand", "Freigabe-ID");
            assertThat(tool.calls.get()).isZero();
            ToolApprovalRequest pending = store.findByStatus(ToolApprovalStatus.PENDING).get(0);

            approvalService.approve(pending.id(), "token:op");

            assertThat(callback.call(ARGUMENTS)).contains("ausgefuehrt");
            assertThat(tool.calls.get()).isEqualTo(1);
            assertThat(store.findById(pending.id()).orElseThrow().status()).isEqualTo(ToolApprovalStatus.USED);

            String reused = callback.call(ARGUMENTS);
            assertThat(reused).contains("Freigabe erforderlich");
            assertThat(tool.calls.get()).isEqualTo(1);
        }
    }

    @Test
    void readOnlyToolsAndUntaintedRunExecuteWithoutApproval() {
        ReadFileTool readTool = new ReadFileTool();
        CommandTool commandTool = new CommandTool();
        ReadOnlyMcpTool mcpTool = new ReadOnlyMcpTool();

        try (var _ = TaintContext.activate(taintedState(), RUN_ID)) {
            assertThat(gatedCallback(readTool, false).call("{}")).contains("inhalt");
            assertThat(gatedCallback(mcpTool, true).call("{}")).contains("mcp-read");
        }
        try (var _ = TaintContext.activate(new TaintState(), "run-2")) {
            assertThat(gatedCallback(commandTool, false).call("{}")).contains("ausgefuehrt");
            assertThat(gatedCallback(readTool, false).call("{}")).contains("inhalt");
        }

        assertThat(store.findByStatus(ToolApprovalStatus.PENDING)).isEmpty();
        assertThat(commandTool.calls.get()).isEqualTo(1);
    }

    @Test
    void callerContextAndBudgetTakePrecedenceAndApprovalCannotLiftThem() {
        CommandTool tool = new CommandTool();
        ToolCallback callback = gatedCallback(tool, false);

        try (var _ = TaintContext.activate(taintedState(), RUN_ID)) {
            String id = approvalService.authorize("runCommand", ARGUMENTS, false).approvalId();
            approvalService.approve(id, "token:op");
            CallerContext restricted = new CallerContext("token:k1", null, false, true, null);
            try (var _ = CallerContextHolder.activate(restricted)) {
                assertThat(callback.call(ARGUMENTS)).contains("nicht freigegeben");
            }
            assertThat(tool.calls.get()).isZero();
            assertThat(store.findById(id).orElseThrow().status()).isEqualTo(ToolApprovalStatus.APPROVED);

            RunBudget budget = new RunBudget(Duration.ZERO, 1, 0);
            try (var _ = RunBudgetContext.activate(budget)) {
                budget.beforeToolCall();
                assertThatThrownBy(() -> callback.call(ARGUMENTS))
                        .isInstanceOf(RunBudgetExceededException.class);
            }
            assertThat(tool.calls.get()).isZero();
        }

        assertThat(store.findByStatus(ToolApprovalStatus.PENDING)).isEmpty();
        assertThat(store.findById(approvalId(store)).orElseThrow().status())
                .isEqualTo(ToolApprovalStatus.APPROVED);
        assertThat(tool.calls.get()).isZero();
    }

    private static String approvalId(InMemoryToolApprovalStore store) {
        return store.findByStatus(ToolApprovalStatus.APPROVED).get(0).id();
    }

    @Test
    void ungatedCallbackStillRunsWriteToolWhenNoServiceIsWired() {
        CommandTool tool = new CommandTool();
        ToolCallback callback = new BudgetedToolCallback(ToolCallbacks.from(tool)[0], TelemetryPort.noop());

        try (var _ = TaintContext.activate(taintedState(), RUN_ID)) {
            assertThat(callback.call("{}")).contains("ausgefuehrt");
        }

        assertThat(tool.calls.get()).isEqualTo(1);
        assertThat(store.findByStatus(ToolApprovalStatus.PENDING)).isEmpty();
    }

    @Test
    void readOnlyHintDoesNotApplyToMissingToolName() {
        ReadOnlyMcpTool mcpTool = new ReadOnlyMcpTool();
        try (var _ = TaintContext.activate(taintedState(), RUN_ID)) {
            assertThat(gatedCallback(mcpTool, true).call("{}")).contains("mcp-read");
        }
        assertThat(approvalService.isWriteTool("mcp_tool", false)).isTrue();
        assertThat(approvalService.isWriteTool("mcp_tool", true)).isFalse();
    }

    static final class CommandTool implements AgentTool {

        private final AtomicInteger calls = new AtomicInteger();

        @Tool(name = "runCommand", description = "Simuliert einen Shell-Aufruf.")
        public String run() {
            return "ausgefuehrt " + calls.incrementAndGet();
        }
    }

    static final class ReadFileTool implements AgentTool {

        @Tool(name = "readFile", description = "Liest eine Datei.")
        public String read() {
            return "inhalt";
        }
    }

    static final class ReadOnlyMcpTool implements AgentTool {

        @Tool(name = "mcp_read", description = "Simuliert ein read-only MCP-Tool.")
        public String read() {
            return "mcp-read";
        }
    }
}
