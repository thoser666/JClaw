package biz.brumm.config;

import biz.brumm.domain.service.AuditService;
import biz.brumm.domain.service.AuthService;
import biz.brumm.infrastructure.adapter.in.web.AuthInterceptor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableConfigurationProperties(AuthProperties.class)
@ConditionalOnProperty(prefix = "jclaw.auth", name = "enabled", havingValue = "true")
public class AuthConfiguration implements WebMvcConfigurer {

    private final AuthService authService;
    private final AuthProperties properties;
    private final AuditService auditService;

    public AuthConfiguration(AuthService authService, AuthProperties properties, AuditService auditService) {
        this.authService = authService;
        this.properties = properties;
        this.auditService = auditService;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AuthInterceptor(authService, properties, auditService))
                .addPathPatterns("/api/**")
                // health/ready/status bleiben offen: Docker und Reverse-Proxy fragen sie ohne Token ab.
                // /api/v1/auth/** ist dagegen geschuetzt (Token + System-Rolle, Bootstrap nur lokal/Secret).
                .excludePathPatterns("/api/v1/gateway/status", "/api/v1/gateway/health",
                        "/api/v1/gateway/ready");
    }
}
