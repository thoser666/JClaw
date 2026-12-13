package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.OpenAiProperties;
import biz.brumm.domain.model.HealthCheck;
import biz.brumm.domain.port.out.HealthCheckPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Modell-Pruefung fuer den Readiness-Endpoint, wenn ein OpenAI-kompatibler Endpunkt der
 * Provider ist.
 * <p>
 * Fragt {@code GET /v1/models} mit dem konfigurierten Key ab. Nicht jede OpenAI-kompatible
 * Implementierung beantwortet die Modell-Liste; dann meldet die Pruefung {@code DOWN} mit dem
 * HTTP-Status, statt eine falsche Gesundheit zu behaupten.
 */
@Component
@ConditionalOnProperty(prefix = "jclaw.ai", name = "provider", havingValue = "openai")
public class OpenAiModelHealthCheck implements HealthCheckPort {

    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();
    private final OpenAiProperties properties;

    public OpenAiModelHealthCheck(OpenAiProperties properties) {
        this.properties = properties;
    }

    @Override
    public String component() {
        return "model";
    }

    @Override
    public HealthCheck check() {
        String baseUrl = properties.baseUrl() == null ? "" : properties.baseUrl().strip();
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/models"))
                .timeout(TIMEOUT)
                .GET();
        if (properties.apiKey() != null && !properties.apiKey().isBlank()) {
            request.header("Authorization", "Bearer " + properties.apiKey());
        }
        try {
            HttpResponse<String> response = httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() > 299) {
                return HealthCheck.down(component(), "Modell-Endpunkt antwortet mit HTTP " + response.statusCode());
            }
            int count = modelCount(response.body());
            return HealthCheck.up(component(),
                    "Modell-Endpunkt erreichbar (Modell '" + properties.model() + "', " + count + " gemeldet)");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return HealthCheck.down(component(), "Pruefung unterbrochen");
        } catch (IOException | RuntimeException e) {
            return HealthCheck.down(component(), "Modell-Endpunkt nicht erreichbar: " + reasonOf(e));
        }
    }

    /** {@code ConnectException.getMessage()} ist oft {@code null}; dann zaehlt der Typ. */
    private static String reasonOf(Exception e) {
        return e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
    }

    private int modelCount(String body) {
        if (body == null || body.isBlank()) {
            return 0;
        }
        try {
            JsonNode data = mapper.readTree(body).path("data");
            return data.isArray() ? data.size() : 0;
        } catch (RuntimeException e) {
            // Gueltige Antwort, aber kein JSON — die Erreichbarkeit zaehlt, nicht die Liste.
            return 0;
        }
    }
}
