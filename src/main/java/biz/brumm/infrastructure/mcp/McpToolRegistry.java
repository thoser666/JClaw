package biz.brumm.infrastructure.mcp;

import biz.brumm.config.McpToolProperties;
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
 * anderen MCP-Tools gelten fail-closed als schreibend.</p>
 */
public final class McpToolRegistry implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(McpToolRegistry.class);

    private static final String CLIENT_NAME = "jclaw";
    private static final String CLIENT_VERSION = "0.0.1";
    private static final String FALLBACK_SERVER_NAME = "mcp";

    private final List<McpSyncClient> clients;
    private final List<ToolCallback> toolCallbacks;
    private final Set<String> readOnlyToolNames;

    public McpToolRegistry(List<McpSyncClient> clients) {
        this.clients = List.copyOf(clients);
        List<ToolCallback> callbacks = new ArrayList<>();
        Set<String> readOnly = new LinkedHashSet<>();
        for (McpSyncClient client : this.clients) {
            registerClientTools(client, callbacks, readOnly);
        }
        this.toolCallbacks = List.copyOf(callbacks);
        this.readOnlyToolNames = Set.copyOf(readOnly);
    }

    private void registerClientTools(McpSyncClient client, List<ToolCallback> callbacks, Set<String> readOnly) {
        McpSchema.ListToolsResult result = client.listTools();
        List<McpSchema.Tool> tools = result == null || result.tools() == null ? List.of() : result.tools();
        for (McpSchema.Tool tool : tools) {
            String prefixedName = sanitize(serverName(client)) + "_" + sanitize(tool.name());
            callbacks.add(SyncMcpToolCallback.builder()
                    .mcpClient(client)
                    .tool(tool)
                    .prefixedToolName(prefixedName)
                    .build());
            if (tool.annotations() != null && Boolean.TRUE.equals(tool.annotations().readOnlyHint())) {
                readOnly.add(prefixedName);
            }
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

    /**
     * Verbindet sich mit allen konfigurierten Servern und liefert die fertige Registry.
     * Scheitert eine Verbindung, wird sofort eine Ausnahme geworfen (Fail-Fast).
     */
    public static McpToolRegistry connect(McpToolProperties properties) {
        List<McpSyncClient> clients = new ArrayList<>();
        Duration timeout = properties.effectiveRequestTimeout();
        for (Map.Entry<String, McpToolProperties.Server> entry : properties.servers().entrySet()) {
            log.info("Verbinde mit MCP-Server '{}' ...", entry.getKey());
            try {
                clients.add(connect(entry.getValue(), timeout));
            } catch (RuntimeException ex) {
                throw new IllegalStateException(
                        "Verbindung zu MCP-Server '%s' fehlgeschlagen".formatted(entry.getKey()), ex);
            }
        }
        return new McpToolRegistry(clients);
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

    static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("[^a-zA-Z0-9_-]", "_");
    }
}
