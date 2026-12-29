package biz.brumm.infrastructure.mcp;

import biz.brumm.config.McpConsentProperties;
import biz.brumm.domain.model.AuditEventTypes;
import biz.brumm.domain.model.AuditOutcome;
import biz.brumm.domain.model.McpConsentStatus;
import biz.brumm.domain.model.McpServerInfo;
import biz.brumm.domain.model.McpToolInfo;
import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.McpConsentService;
import biz.brumm.support.InMemoryMcpConsentStore;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpToolRegistryConsentTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
    private static final String ADD = "Math_Server_add";
    private static final String READ = "Math_Server_read";
    private static final String SERVER_ID = "Math_Server";

    private static McpSyncClient client() {
        McpSyncClient client = mock(McpSyncClient.class);
        when(client.getCurrentInitializationResult()).thenReturn(new McpSchema.InitializeResult("2025-03-26",
                McpSchema.ServerCapabilities.builder().tools(true).build(),
                new McpSchema.Implementation("Math Server", "1.0.0"), null));
        when(client.getClientInfo()).thenReturn(new McpSchema.Implementation("jclaw", "0.0.1"));
        when(client.getClientCapabilities()).thenReturn(McpSchema.ClientCapabilities.builder().build());
        McpSchema.Tool read = McpSchema.Tool.builder()
                .name("read")
                .description("Reads values")
                .inputSchema(new McpSchema.JsonSchema("object", Map.of(), List.of(), false, null, null))
                .annotations(McpSchema.ToolAnnotations.builder().readOnlyHint(true).build())
                .build();
        McpSchema.Tool add = McpSchema.Tool.builder()
                .name("add")
                .description("Adds two numbers")
                .inputSchema(new McpSchema.JsonSchema("object", Map.of(), List.of(), false, null, null))
                .build();
        when(client.listTools()).thenReturn(new McpSchema.ListToolsResult(List.of(add, read), null));
        when(client.callTool(any(McpSchema.CallToolRequest.class)))
                .thenReturn(McpSchema.CallToolResult.builder().addTextContent("5").isError(false).build());
        return client;
    }

    private static McpConsentService service(InMemoryMcpConsentStore store, AuditService audit,
                                             McpConsentProperties properties) {
        return new McpConsentService(store, properties, audit, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void registryRegistersDescriptorsAndBlocksPendingCallsUntilApproved() {
        InMemoryMcpConsentStore store = new InMemoryMcpConsentStore();
        AuditService audit = mock(AuditService.class);
        McpConsentService service = service(store, audit, McpConsentProperties.defaults());
        McpSyncClient client = client();
        McpToolRegistry registry = new McpToolRegistry(List.of(client), service);

        assertThat(registry.servers()).containsExactly(new McpServerInfo(SERVER_ID, "Math Server"));
        assertThat(registry.tools()).extracting(McpToolInfo::toolName).containsExactly(ADD, READ);
        assertThat(registry.tools()).filteredOn(tool -> tool.toolName().equals(READ)).singleElement()
                .satisfies(tool -> {
                    assertThat(tool.readOnlyHint()).isTrue();
                    assertThat(tool.rawToolName()).isEqualTo("read");
                    assertThat(tool.description()).isEqualTo("Reads values");
                });
        assertThat(registry.isMcpTool(ADD)).isTrue();
        assertThat(registry.isMcpTool("getCurrentDateTime")).isFalse();
        assertThat(registry.isToolAllowedByConsent("getCurrentDateTime")).isTrue();
        assertThat(registry.isToolAllowedByConsent(ADD)).isFalse();

        String blocked = registry.toolCallbacks().get(0).call("{}");

        assertThat(blocked).contains(ADD, "nicht freigegeben");
        verify(client, never()).callTool(any(McpSchema.CallToolRequest.class));
        ArgumentCaptor<Map<String, String>> metadata = metadataCaptor();
        verify(audit).recordBestEffort(eq(AuditEventTypes.MCP_CONSENT_BLOCKED), eq(AuditOutcome.BLOCKED),
                eq("agent"), isNull(), eq(ADD), metadata.capture());
        assertThat(metadata.getValue()).containsEntry("server", SERVER_ID).containsEntry("status", "PENDING");

        service.decideTool(ADD, McpConsentStatus.APPROVED, "token:op");

        assertThat(registry.toolCallbacks().get(0).call("{}")).contains("5");
        verify(client).callTool(any(McpSchema.CallToolRequest.class));
    }

    @Test
    void revocationTakesEffectImmediatelyForAlreadyLoadedCallbacks() {
        InMemoryMcpConsentStore store = new InMemoryMcpConsentStore();
        AuditService audit = mock(AuditService.class);
        McpConsentService service = service(store, audit, McpConsentProperties.defaults());
        McpSyncClient client = client();
        McpToolRegistry registry = new McpToolRegistry(List.of(client), service);
        service.decideServer(SERVER_ID, McpConsentStatus.APPROVED, "token:op");
        var loadedAdd = registry.toolCallbacks().get(0);
        var loadedRead = registry.toolCallbacks().get(1);

        service.decideTool(ADD, McpConsentStatus.REJECTED, "token:op");

        assertThat(loadedAdd.call("{}")).contains("nicht freigegeben");
        assertThat(loadedRead.call("{}")).contains("5");
        verify(client, org.mockito.Mockito.times(1)).callTool(any(McpSchema.CallToolRequest.class));

        service.decideServer(SERVER_ID, McpConsentStatus.REJECTED, "token:op");
        assertThat(loadedRead.call("{}")).contains("nicht freigegeben");
        assertThat(registry.isToolAllowedByConsent(READ)).isFalse();
        verify(client, org.mockito.Mockito.times(1)).callTool(any(McpSchema.CallToolRequest.class));
    }

    @Test
    void autoApprovedAndOptOutRegistriesExecuteWithoutToolApproval() {
        McpSyncClient autoClient = client();
        InMemoryMcpConsentStore autoStore = new InMemoryMcpConsentStore();
        McpConsentService autoService = service(autoStore, null,
                new McpConsentProperties(true, List.of(SERVER_ID)));
        McpToolRegistry autoRegistry = new McpToolRegistry(List.of(autoClient), autoService);

        assertThat(autoRegistry.isToolAllowedByConsent(ADD)).isTrue();
        assertThat(autoRegistry.toolCallbacks().get(0).call("{}")).contains("5");
        verify(autoClient).callTool(any(McpSchema.CallToolRequest.class));

        McpSyncClient legacyClient = client();
        McpConsentService disabled = service(new InMemoryMcpConsentStore(), null,
                new McpConsentProperties(false, List.of()));
        McpToolRegistry legacyRegistry = new McpToolRegistry(List.of(legacyClient), disabled);

        assertThat(legacyRegistry.isToolAllowedByConsent(ADD)).isTrue();
        assertThat(legacyRegistry.toolCallbacks().get(0).call("{}")).contains("5");
    }

    private static ArgumentCaptor<Map<String, String>> metadataCaptor() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> captor = ArgumentCaptor.forClass(Map.class);
        return captor;
    }
}
