package biz.brumm.domain.port.out;

import biz.brumm.domain.model.McpServerConsent;
import biz.brumm.domain.model.McpToolConsent;

import java.util.List;
import java.util.Optional;

/** Persistenz-Port fuer MCP-Freigaben (Server und Tools). */
public interface McpConsentStore {

    McpServerConsent saveServer(McpServerConsent consent);

    Optional<McpServerConsent> findServer(String serverId);

    List<McpServerConsent> findAllServers();

    McpToolConsent saveTool(McpToolConsent consent);

    Optional<McpToolConsent> findTool(String toolName);

    List<McpToolConsent> findAllTools();
}
