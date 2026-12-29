package biz.brumm.infrastructure.mcp;

import biz.brumm.domain.service.McpConsentService;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

/**
 * Umhuellt ein MCP-Tool mit der Freigabepruefung unmittelbar vor jeder Ausfuehrung.
 * Der Status wird pro Aufruf aus dem Store gelesen, damit ein Widerruf sofort wirkt,
 * auch wenn das Tool-Schema bereits geladen wurde.
 */
final class McpConsentToolCallback implements ToolCallback {

    private final ToolCallback delegate;
    private final String toolName;
    private final McpConsentService consentService;

    McpConsentToolCallback(ToolCallback delegate, String toolName, McpConsentService consentService) {
        this.delegate = delegate;
        this.toolName = toolName;
        this.consentService = consentService;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(String toolInput) {
        if (!consentService.authorizeExecution(toolName)) {
            return consentService.blockedMessage(toolName);
        }
        return delegate.call(toolInput);
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        if (!consentService.authorizeExecution(toolName)) {
            return consentService.blockedMessage(toolName);
        }
        return delegate.call(toolInput, toolContext);
    }
}
