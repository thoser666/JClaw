package biz.brumm.config;

import biz.brumm.infrastructure.adapter.in.web.RemoteControlInterceptor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registriert das Zugriffs-Gate für die Fernsteuerungs-APIs.
 * <p>
 * Die Endpunkte bleiben Teil der API-Oberfläche (siehe {@code ApiSurfaceConformityTest}),
 * sind aber ohne explizite Freigabe mit 403 gesperrt.
 */
@Configuration
@EnableConfigurationProperties(RemoteControlProperties.class)
public class RemoteControlConfiguration implements WebMvcConfigurer {

    private final RemoteControlProperties properties;
    private final Environment environment;

    public RemoteControlConfiguration(RemoteControlProperties properties, Environment environment) {
        this.properties = properties;
        this.environment = environment;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        boolean authEnabled = environment.getProperty("jclaw.auth.enabled", Boolean.class, false);
        registry.addInterceptor(new RemoteControlInterceptor(properties, authEnabled))
                .addPathPatterns("/api/v1/computer-use/**", "/api/v1/browser/**");
    }
}
