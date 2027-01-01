package biz.brumm.config;

import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.CredentialLeakGuard;
import biz.brumm.infrastructure.adapter.out.ai.tool.ShellTool;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

@Configuration
public class ShellToolConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "jclaw.agent.shelltool", name = "enabled", havingValue = "true")
    public ShellTool shellTool(ShellToolProperties properties, SandboxProperties sandboxProperties,
                               ObjectProvider<AuditService> auditService,
                               ObjectProvider<CredentialLeakGuard> credentialLeakGuard) {
        return new ShellTool(Path.of(properties.effectiveWorkdir()), properties.effectiveTimeout(),
                properties.effectiveMaxOutputChars(), properties.allowedEnvironmentVariables(),
                sandboxProperties, auditService.getIfAvailable(), credentialLeakGuard.getIfAvailable());
    }
}
