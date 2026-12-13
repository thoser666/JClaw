package biz.brumm.infrastructure.adapter.in.web;

import biz.brumm.domain.model.HealthCheck;
import biz.brumm.domain.model.HealthReport;
import biz.brumm.domain.service.HealthService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * REST-API für Gateway-Status und System-Informationen.
 * Bietet {@code GET /api/v1/gateway/status}, {@code /info}, {@code /health} (Liveness) und
 * {@code /ready} (Readiness fuer Docker und Reverse-Proxy).
 */
@RestController
@RequestMapping("/api/v1/gateway")
public class GatewayRestController {

    private final Instant startedAt = Instant.now();
    private final HealthService healthService;

    public GatewayRestController(HealthService healthService) {
        this.healthService = healthService;
    }

    @Value("${spring.application.name:jclaw}")
    private String applicationName;

    @Value("${server.port:8080}")
    private int serverPort;

    @Value("${jclaw.agent.max-iterations:8}")
    private int maxIterations;

    @Value("${jclaw.session.reset-mode:none}")
    private String sessionResetMode;

    /**
     * Gibt den aktuellen Gateway-Status zurück.
     */
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> getStatus() {
        return ResponseEntity.ok(Map.of(
                "status", "running",
                "startedAt", startedAt.toString(),
                "uptime", uptimeSeconds()
        ));
    }

    /**
     * Liveness: antwortet, solange der Prozess laeuft. Prueft keine Abhaengigkeiten, damit
     * Docker den Container nicht wegen eines kurzfristig fehlenden Modells neu startet.
     */
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "uptime", uptimeSeconds()
        ));
    }

    /**
     * Readiness: prueft Datenbank und Modell. Antwortet mit 503, wenn ein Teil nicht benutzbar
     * ist, damit Docker und Proxy keine Anfragen an eine unbrauchbare Instanz schicken.
     */
    @GetMapping("/ready")
    public ResponseEntity<Map<String, Object>> ready() {
        HealthReport report = healthService.readiness();
        Map<String, Object> checks = new LinkedHashMap<>();
        for (HealthCheck check : report.checks()) {
            checks.put(check.component(), Map.of(
                    "status", check.healthy() ? "UP" : "DOWN",
                    "detail", check.detail()
            ));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", report.ready() ? "UP" : "DOWN");
        body.put("checkedAt", report.checkedAt().toString());
        body.put("checks", checks);
        return ResponseEntity.status(report.ready() ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }

    /**
     * Gibt System-Informationen über den Gateway zurück.
     */
    @GetMapping("/info")
    public ResponseEntity<Map<String, Object>> getInfo() {
        return ResponseEntity.ok(Map.of(
                "name", applicationName,
                "version", getVersion(),
                "serverPort", serverPort,
                "config", Map.of(
                        "maxIterations", maxIterations,
                        "sessionResetMode", sessionResetMode
                )
        ));
    }

    private long uptimeSeconds() {
        return Instant.now().getEpochSecond() - startedAt.getEpochSecond();
    }

    private String getVersion() {
        return getClass().getPackage().getImplementationVersion() != null
                ? getClass().getPackage().getImplementationVersion()
                : "dev";
    }
}
