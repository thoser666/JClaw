package biz.brumm.support;

import biz.brumm.domain.model.McpServerConsent;
import biz.brumm.domain.model.McpToolConsent;
import biz.brumm.domain.port.out.McpConsentStore;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Einfacher In-Memory-Speicher fuer Tests der MCP-Freigabe (Issue #66). */
public class InMemoryMcpConsentStore implements McpConsentStore {

    private final Map<String, McpServerConsent> servers = new LinkedHashMap<>();
    private final Map<String, McpToolConsent> tools = new LinkedHashMap<>();

    @Override
    public synchronized McpServerConsent saveServer(McpServerConsent consent) {
        servers.put(consent.serverId(), consent);
        return consent;
    }

    @Override
    public synchronized Optional<McpServerConsent> findServer(String serverId) {
        return Optional.ofNullable(servers.get(serverId));
    }

    @Override
    public synchronized List<McpServerConsent> findAllServers() {
        return servers.values().stream()
                .sorted(Comparator.comparing(McpServerConsent::serverId))
                .toList();
    }

    @Override
    public synchronized McpToolConsent saveTool(McpToolConsent consent) {
        tools.put(consent.toolName(), consent);
        return consent;
    }

    @Override
    public synchronized Optional<McpToolConsent> findTool(String toolName) {
        return Optional.ofNullable(tools.get(toolName));
    }

    @Override
    public synchronized List<McpToolConsent> findAllTools() {
        return tools.values().stream()
                .sorted(Comparator.comparing(McpToolConsent::toolName))
                .toList();
    }
}
