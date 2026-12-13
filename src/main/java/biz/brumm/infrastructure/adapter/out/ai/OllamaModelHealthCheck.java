package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.domain.model.HealthCheck;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

/**
 * Modell-Pruefung fuer den Readiness-Endpoint, wenn Ollama der Provider ist.
 * <p>
 * Fragt {@code GET /api/tags} ab: erreichbar ist nicht genug, das konfigurierte Modell
 * muss auch geladen sein. Sonst antwortet der Agent mit Fehlern, obwohl der Prozess laeuft.
 * Kein Chat-Aufruf — die Pruefung soll nur lesen und nichts kosten.
 */
@Component
@ConditionalOnProperty(prefix = "jclaw.ai", name = "provider", havingValue = "ollama", matchIfMissing = true)
public class OllamaModelHealthCheck extends ModelEndpointHealthCheck {

    private final ObjectMapper mapper = new ObjectMapper();
    private final String model;

    public OllamaModelHealthCheck(
            @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String baseUrl,
            @Value("${spring.ai.ollama.chat.options.model:qwen3:8b}") String model) {
        super(baseUrl);
        this.model = model;
    }

    @Override
    String name() {
        return "Ollama";
    }

    @Override
    HealthCheck probe() throws IOException, InterruptedException {
        HttpResponse<String> response = send(request("/api/tags"));
        if (response.statusCode() != 200) {
            return HealthCheck.down(component(), "Ollama antwortet mit HTTP " + response.statusCode());
        }
        List<String> names = modelNames(mapper.readTree(response.body()));
        if (isLoaded(names)) {
            return HealthCheck.up(component(), "Ollama erreichbar, Modell '" + model + "' geladen");
        }
        return HealthCheck.down(component(),
                "Ollama erreichbar, Modell '" + model + "' fehlt (" + names.size() + " geladen)");
    }

    private boolean isLoaded(List<String> names) {
        return names.contains(model) || names.contains(model + ":latest");
    }

    private static List<String> modelNames(JsonNode root) {
        List<String> names = new ArrayList<>();
        for (JsonNode node : root.path("models")) {
            String name = node.path("name").asString("");
            if (name.isBlank()) {
                name = node.path("model").asString("");
            }
            if (!name.isBlank()) {
                names.add(name);
            }
        }
        return names;
    }
}
