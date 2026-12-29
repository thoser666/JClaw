package biz.brumm.infrastructure.mcp;

import biz.brumm.config.McpToolProperties;
import biz.brumm.domain.model.McpServerInfo;
import biz.brumm.domain.model.McpToolInfo;
import biz.brumm.domain.service.McpConsentService;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.SyncMcpToolCallback;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.util.JacksonUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Hält die Verbindungen zu den konfigurierten MCP-Servern und stellt deren Tools als
 * Spring-AI-{@link ToolCallback}s bereit. Die Modell-seitigen Tool-Namen werden mit dem
 * bereinigten Server-Namen präfigiert ({@code <server>_<tool>}).
 *
 * <p>Tools mit {@code readOnlyHint=true} werden als read-only gemeldet (Issue #61); alle
 * anderen MCP-Tools gelten fail-closed als schreibend. Mit verdrahtetem
 * {@link McpConsentService} (Issue #66) werden Server/Tools registriert und jeder Aufruf
 * unmittelbar vor der Ausfuehrung gegen die Betreiber-Freigabe geprueft.</p>
 */
public final class McpToolRegistry implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(McpToolRegistry.class);

    private static final String CLIENT_NAME = "jclaw";
    private static final String CLIENT_VERSION = "0.0.1";
    private static final String FALLBACK_SERVER_NAME = "mcp";

    private final List<McpSyncClient> clients;
    private final List<ToolCallback> toolCallbacks;
    private final Set<String> readOnlyToolNames;
    private final Set<String> mcpToolNames;
    private final List<McpServerInfo> servers;
    private final List<McpToolInfo> tools;
    private final McpConsentService consentService;

    public McpToolRegistry(List<McpSyncClient> clients) {
        this(new ServerClients(legacyServerClients(clients)), null);
    }

    public McpToolRegistry(List<McpSyncClient> clients, McpConsentService consentService) {
        this(new ServerClients(legacyServerClients(clients)), consentService);
    }

    private McpToolRegistry(ServerClients serverClients, McpConsentService consentService) {
        this.consentService = consentService;
        List<McpSyncClient> clientList = new ArrayList<>();
        List<ToolCallback> callbacks = new ArrayList<>();
        Set<String> readOnly = new LinkedHashSet<>();
        Set<String> toolNames = new LinkedHashSet<>();
        List<McpServerInfo> serverInfos = new ArrayList<>();
        List<McpToolInfo> toolInfos = new ArrayList<>();
        for (ServerClient serverClient : serverClients.entries()) {
            clientList.add(serverClient.client());
            registerClientTools(serverClient, callbacks, readOnly, toolNames, serverInfos, toolInfos);
        }
        this.clients = List.copyOf(clientList);
        this.toolCallbacks = List.copyOf(callbacks);
        this.readOnlyToolNames = Set.copyOf(readOnly);
        this.mcpToolNames = Set.copyOf(toolNames);
        this.servers = List.copyOf(serverInfos);
        this.tools = List.copyOf(toolInfos);
        if (consentService != null) {
            consentService.registerDiscovered(this.servers, this.tools);
        }
    }

    private static List<ServerClient> legacyServerClients(List<McpSyncClient> clients) {
        if (clients == null) {
            return List.of();
        }
        return clients.stream()
                .map(client -> new ServerClient(sanitize(serverName(client)), client))
                .toList();
    }

    private void registerClientTools(ServerClient serverClient, List<ToolCallback> callbacks,
                                     Set<String> readOnly, Set<String> toolNames,
                                     List<McpServerInfo> serverInfos, List<McpToolInfo> toolInfos) {
        McpSyncClient client = serverClient.client();
        String displayName = serverName(client);
        String serverId = serverClient.serverId() == null || serverClient.serverId().isBlank()
                ? sanitize(displayName) : serverClient.serverId();
        serverInfos.add(new McpServerInfo(serverId, displayName));
        McpSchema.ListToolsResult result = client.listTools();
        List<McpSchema.Tool> discovered = result == null || result.tools() == null ? List.of() : result.tools();
        for (McpSchema.Tool tool : discovered) {
            String prefixedName = sanitize(displayName) + "_" + sanitize(tool.name());
            boolean readOnlyHint = tool.annotations() != null && Boolean.TRUE.equals(tool.annotations().readOnlyHint());
            ToolCallback delegate = SyncMcpToolCallback.builder()
                    .mcpClient(client)
                    .tool(tool)
                    .prefixedToolName(prefixedName)
                    .build();
            ToolCallback callback = consentService == null
                    ? delegate : new McpConsentToolCallback(delegate, prefixedName, consentService);
            callbacks.add(callback);
            toolNames.add(prefixedName);
            if (readOnlyHint) {
                readOnly.add(prefixedName);
            }
            toolInfos.add(new McpToolInfo(serverId, displayName, prefixedName, tool.name(),
                    tool.description(), readOnlyHint));
        }
    }

    private static String serverName(McpSyncClient client) {
        McpSchema.InitializeResult init = client.getCurrentInitializationResult();
        if (init != null && init.serverInfo() != null
                && init.serverInfo().name() != null && !init.serverInfo().name().isBlank()) {
            return init.serverInfo().name();
        }
        return FALLBACK_SERVER_NAME;
    }

    /** Verbindet sich mit allen konfigurierten Servern (ohne Consent-Gate, Legacy/Test). */
    public static McpToolRegistry connect(McpToolProperties properties) {
        return connect(properties, null);
    }

    /**
     * Verbindet sich mit allen konfigurierten Servern und liefert die fertige Registry.
     * Scheitert eine Verbindung, wird sofort eine Ausnahme geworfen (Fail-Fast). Die
     * Konfigurationsnamen der Server dienen als stabile Server-IDs fuer die Freigabe.
     */
    public static McpToolRegistry connect(McpToolProperties properties, McpConsentService consentService) {
        List<ServerClient> serverClients = new ArrayList<>();
        Duration timeout = properties.effectiveRequestTimeout();
        for (Map.Entry<String, McpToolProperties.Server> entry : properties.servers().entrySet()) {
            log.info("Verbinde mit MCP-Server '{}' ...", entry.getKey());
            try {
                serverClients.add(new ServerClient(entry.getKey(), connect(entry.getValue(), timeout)));
            } catch (RuntimeException ex) {
                throw new IllegalStateException(
                        "Verbindung zu MCP-Server '%s' fehlgeschlagen".formatted(entry.getKey()), ex);
            }
        }
        return new McpToolRegistry(new ServerClients(serverClients), consentService);
    }

    private static McpSyncClient connect(McpToolProperties.Server server, Duration requestTimeout) {
        McpClientTransport transport;
        if (server.url() != null && !server.url().isBlank()) {
            HttpClientStreamableHttpTransport.Builder builder = HttpClientStreamableHttpTransport.builder(server.url());
            if (server.endpoint() != null && !server.endpoint().isBlank()) {
                builder.endpoint(server.endpoint());
            }
            transport = builder.build();
        } else {
            ServerParameters parameters = ServerParameters.builder(server.command())
                    .args(server.args())
                    .env(server.env())
                    .build();
            transport = new StdioClientTransport(parameters, new JacksonMcpJsonMapper(JacksonUtils.getDefaultJsonMapper()));
        }

        McpSyncClient client = McpClient.sync(transport)
                .requestTimeout(requestTimeout)
                .clientInfo(new McpSchema.Implementation(CLIENT_NAME, CLIENT_VERSION))
                .build();
        client.initialize();
        return client;
    }

    public List<ToolCallback> toolCallbacks() {
        return toolCallbacks;
    }

    /** Namen der MCP-Tools, die der Server ausdruecklich als read-only gekennzeichnet hat. */
    public Set<String> readOnlyToolNames() {
        return readOnlyToolNames;
    }

    public List<McpServerInfo> servers() {
        return servers;
    }

    public List<McpToolInfo> tools() {
        return tools;
    }

    public boolean isMcpTool(String toolName) {
        return mcpToolNames.contains(toolName);
    }

    /**
     * Liefert true fuer Nicht-MCP-Tools und fuer MCP-Tools, die aktuell freigegeben sind.
     * Nicht-MCP-Tools werden von der MCP-Freigabe nicht beruehrt.
     */
    public boolean isToolAllowedByConsent(String toolName) {
        if (consentService == null || !mcpToolNames.contains(toolName)) {
            return true;
        }
        return consentService.isApproved(toolName);
    }

    @Override
    public void close() {
        for (McpSyncClient client : clients) {
            try {
                client.close();
            } catch (RuntimeException ex) {
                log.warn("MCP-Client konnte nicht geschlossen werden.", ex);
            }
        }
    }

    private record ServerClient(String serverId, McpSyncClient client) {
    }

    private record ServerClients(List<ServerClient> entries) {
    }

    static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("[^a-zA-Z0-9_-]", "_");
    }
}
