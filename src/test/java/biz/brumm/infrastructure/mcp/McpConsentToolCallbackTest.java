package biz.brumm.infrastructure.mcp;

import biz.brumm.domain.service.McpConsentService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpConsentToolCallbackTest {

    private static final String TOOL = "math_add";
    private static final String INPUT = "{\"a\":2,\"b\":3}";

    @Test
    void blockedToolNeverCallsDelegateOnEitherCallVariant() {
        ToolCallback delegate = mock(ToolCallback.class);
        McpConsentService consent = mock(McpConsentService.class);
        when(consent.authorizeExecution(TOOL)).thenReturn(false);
        when(consent.blockedMessage(TOOL)).thenReturn("blockiert");
        McpConsentToolCallback callback = new McpConsentToolCallback(delegate, TOOL, consent);

        assertThat(callback.call(INPUT)).isEqualTo("blockiert");
        assertThat(callback.call(INPUT, new ToolContext(Map.of()))).isEqualTo("blockiert");
        verify(delegate, never()).call(INPUT);
        verify(delegate, never()).call(eq(INPUT), any(ToolContext.class));
    }

    @Test
    void approvedToolDelegatesAndForwardsDefinitionAndMetadata() {
        ToolCallback delegate = mock(ToolCallback.class);
        ToolDefinition definition = mock(ToolDefinition.class);
        ToolMetadata metadata = mock(ToolMetadata.class);
        McpConsentService consent = mock(McpConsentService.class);
        when(consent.authorizeExecution(TOOL)).thenReturn(true);
        when(delegate.getToolDefinition()).thenReturn(definition);
        when(delegate.getToolMetadata()).thenReturn(metadata);
        when(delegate.call(INPUT)).thenReturn("5");
        when(delegate.call(eq(INPUT), any(ToolContext.class))).thenReturn("6");
        McpConsentToolCallback callback = new McpConsentToolCallback(delegate, TOOL, consent);

        assertThat(callback.getToolDefinition()).isSameAs(definition);
        assertThat(callback.getToolMetadata()).isSameAs(metadata);
        assertThat(callback.call(INPUT)).isEqualTo("5");
        assertThat(callback.call(INPUT, new ToolContext(Map.of()))).isEqualTo("6");
        verify(delegate).call(INPUT);
        verify(delegate).call(eq(INPUT), any(ToolContext.class));
    }
}
