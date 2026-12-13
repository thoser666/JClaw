package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.domain.model.HealthCheck;
import biz.brumm.domain.port.out.HealthCheckPort;
import org.springframework.beans.factory.annotation.Value;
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
public class OllamaModelHealthCheck implements HealthCheckPort {

    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final ObjectMapper mapper = new ObjectMapper();
    private final String baseUrl;
    private final String model;

    public OllamaModelHealthCheck(
            @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String baseUrl,
            @Value("${spring.ai.ollama.chat.options.model:qwen3:8b}") String model) {
        this.baseUrl = stripTrailingSlash(baseUrl);
        this.model = model;
    }

    @Override
    public String component() {
        return "model";
    }

    @Override
    public HealthCheck check() {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/tags"))
                .timeout(TIMEOUT)
                .GET()
                .build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return HealthCheck.down(component(), "Ollama antwortet mit HTTP " + response.statusCode());
            }
            List<String> names = modelNames(mapper.readTree(response.body()));
            if (isLoaded(names)) {
                return HealthCheck.up(component(), "Ollama erreichbar, Modell '" + model + "' geladen");
            }
            return HealthCheck.down(component(),
                    "Ollama erreichbar, Modell '" + model + "' fehlt (" + names.size() + " geladen)");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return HealthCheck.down(component(), "Pruefung unterbrochen");
        } catch (IOException | RuntimeException e) {
            return HealthCheck.down(component(), "Ollama nicht erreichbar: " + reasonOf(e));
        }
    }

    /** {@code ConnectException.getMessage()} ist oft {@code null}; dann zaehlt der Typ. */
    private static String reasonOf(Exception e) {
        return e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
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

    private static String stripTrailingSlash(String url) {
        String trimmed = url == null ? "" : url.strip();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
