package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.OpenAiProperties;
import biz.brumm.domain.model.HealthCheck;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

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
public class OpenAiModelHealthCheck extends ModelEndpointHealthCheck {

    private final ObjectMapper mapper = new ObjectMapper();
    private final OpenAiProperties properties;

    public OpenAiModelHealthCheck(OpenAiProperties properties) {
        super(properties.baseUrl());
        this.properties = properties;
    }

    @Override
    String name() {
        return "Modell-Endpunkt";
    }

    @Override
    HealthCheck probe() throws IOException, InterruptedException {
        HttpRequest.Builder request = request("/v1/models");
        if (properties.apiKey() != null && !properties.apiKey().isBlank()) {
            request.header("Authorization", "Bearer " + properties.apiKey());
        }
        HttpResponse<String> response = send(request);
        if (response.statusCode() < 200 || response.statusCode() > 299) {
            return HealthCheck.down(component(), "Modell-Endpunkt antwortet mit HTTP " + response.statusCode());
        }
        return HealthCheck.up(component(), "Modell-Endpunkt erreichbar (Modell '" + properties.model()
                + "', " + modelCount(response.body()) + " gemeldet)");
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
