package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.domain.model.HealthCheck;
import biz.brumm.domain.port.out.HealthCheckPort;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Gemeinsamer Teil der Modell-Pruefungen: HTTP-Client mit Zeitlimit, Basis-URL und die
 * Behandlung von Verbindungsfehlern. Die Unterklassen entscheiden nur, wie sie eine
 * gesunde Antwort erkennen.
 */
abstract class ModelEndpointHealthCheck implements HealthCheckPort {

    static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final String baseUrl;

    ModelEndpointHealthCheck(String baseUrl) {
        this.baseUrl = withoutTrailingSlash(baseUrl);
    }

    @Override
    public final String component() {
        return "model";
    }

    @Override
    public final HealthCheck check() {
        try {
            return probe();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return HealthCheck.down(component(), "Pruefung unterbrochen");
        } catch (IOException | RuntimeException e) {
            return HealthCheck.down(component(), name() + " nicht erreichbar: " + reasonOf(e));
        }
    }

    /** Name des Gegenuebers fuer Fehlermeldungen, z. B. {@code Ollama}. */
    abstract String name();

    /** Fuehrt die eigentliche Abfrage aus; Verbindungsfehler faengt {@link #check()}. */
    abstract HealthCheck probe() throws IOException, InterruptedException;

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(TIMEOUT).GET();
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** {@code ConnectException.getMessage()} ist oft {@code null}; dann zaehlt der Typ. */
    static String reasonOf(Exception e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    private static String withoutTrailingSlash(String url) {
        String trimmed = url == null ? "" : url.strip();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
