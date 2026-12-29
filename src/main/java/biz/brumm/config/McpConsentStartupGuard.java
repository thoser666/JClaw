package biz.brumm.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Warnt beim Start, wenn die MCP-Freigabe explizit abgeschaltet wurde (Issue #66).
 */
@Component
public class McpConsentStartupGuard implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(McpConsentStartupGuard.class);

    private final McpConsentProperties properties;

    public McpConsentStartupGuard(McpConsentProperties properties) {
        this.properties = properties;
    }

    @Override
    public void afterPropertiesSet() {
        if (!properties.isRequired()) {
            log.warn("MCP-Consent ist deaktiviert (jclaw.mcp.consent.required=false): "
                    + "MCP-Server und -Tools laufen ohne explizite Betreiber-Freigabe. "
                    + "Nur fuer bewusste Ausnahmen oder Tests verwenden.");
        }
    }
}
