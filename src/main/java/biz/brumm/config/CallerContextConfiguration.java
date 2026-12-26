package biz.brumm.config;

import biz.brumm.domain.service.AuthService;
import biz.brumm.domain.service.CallerContextService;
import biz.brumm.infrastructure.adapter.in.web.CallerContextFilter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Registriert den {@link CallerContextFilter} fuer alle API-Anfragen (P4-31).
 */
@Configuration
public class CallerContextConfiguration {

    @Bean
    public FilterRegistrationBean<CallerContextFilter> callerContextFilter(CallerContextService callerContextService,
                                                                           ObjectProvider<AuthService> authService) {
        FilterRegistrationBean<CallerContextFilter> registration = new FilterRegistrationBean<>(
                new CallerContextFilter(callerContextService, authService.getIfAvailable()));
        registration.addUrlPatterns("/api/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }
}
