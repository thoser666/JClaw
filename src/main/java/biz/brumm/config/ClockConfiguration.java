package biz.brumm.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Uhr als Bean: Dienste, die Zeit messen oder cachen, nehmen sie im Konstruktor entgegen.
 * Tests setzen so eine eigene Uhr ein, statt zu warten.
 */
@Configuration
public class ClockConfiguration {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
