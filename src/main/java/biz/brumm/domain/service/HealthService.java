package biz.brumm.domain.service;

import biz.brumm.domain.model.HealthCheck;
import biz.brumm.domain.model.HealthReport;
import biz.brumm.domain.port.out.HealthCheckPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Sammelt die Zustands-Pruefungen zu einem Readiness-Bericht.
 * <p>
 * Docker und Reverse-Proxy fragen den Endpoint regelmaessig ab. Damit ein Modell-Check
 * nicht bei jeder Anfrage gegen den Provider laeuft, gilt das Ergebnis fuer
 * {@link #CACHE_TTL}. Eine fehlgeschlagene Pruefung wirft nicht, sondern macht nur diesen
 * Teil {@code DOWN} — der Bericht bleibt lesbar.
 */
@Service
public class HealthService {

    private static final Logger log = LoggerFactory.getLogger(HealthService.class);

    /** Kurz halten: ein Neustart des Modells soll schnell sichtbar werden. */
    static final Duration CACHE_TTL = Duration.ofSeconds(5);

    private final List<HealthCheckPort> checks;
    private final Clock clock;

    private HealthReport cached;
    private Instant cachedAt;

    public HealthService(List<HealthCheckPort> checks, Clock clock) {
        this.checks = List.copyOf(checks);
        this.clock = clock;
    }

    /** Liefert den aktuellen Bericht, hoechstens {@link #CACHE_TTL} alt. */
    public synchronized HealthReport readiness() {
        Instant now = clock.instant();
        if (cached != null && Duration.between(cachedAt, now).compareTo(CACHE_TTL) < 0) {
            return cached;
        }
        List<HealthCheck> results = checks.stream().map(HealthService::probe).toList();
        HealthReport report = HealthReport.of(results, now);
        if (!report.ready()) {
            log.warn("Readiness DOWN: {}", report.checks().stream()
                    .filter(check -> !check.healthy())
                    .map(check -> check.component() + " (" + check.detail() + ")")
                    .toList());
        }
        cached = report;
        cachedAt = now;
        return report;
    }

    private static HealthCheck probe(HealthCheckPort port) {
        try {
            return port.check();
        } catch (RuntimeException e) {
            log.warn("Zustands-Pruefung '{}' fehlgeschlagen: {}", port.component(), e.getMessage());
            return HealthCheck.down(port.component(), "Pruefung fehlgeschlagen: " + e.getMessage());
        }
    }
}
