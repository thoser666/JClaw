package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.domain.model.HealthCheck;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class OllamaModelHealthCheckTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void reportsTheConfiguredModelAsHealthyWhenOllamaListsIt() {
        String baseUrl = startServer(200, """
                {"models":[{"name":"qwen3:8b"},{"name":"llama3:latest"}]}""");

        HealthCheck result = new OllamaModelHealthCheck(baseUrl, "qwen3:8b").check();

        assertThat(result.component()).isEqualTo("model");
        assertThat(result.healthy()).isTrue();
        assertThat(result.detail()).contains("qwen3:8b");
    }

    @Test
    void acceptsTheLatestSuffixOfTheConfiguredModel() {
        String baseUrl = startServer(200, """
                {"models":[{"name":"qwen3:8b:latest"}]}""");

        assertThat(new OllamaModelHealthCheck(baseUrl + "/", "qwen3:8b").check().healthy()).isTrue();
    }

    @Test
    void reportsDownWhenTheConfiguredModelIsNotLoaded() {
        String baseUrl = startServer(200, """
                {"models":[{"name":"llama3:latest"}]}""");

        HealthCheck result = new OllamaModelHealthCheck(baseUrl, "qwen3:8b").check();

        assertThat(result.healthy()).isFalse();
        assertThat(result.detail()).contains("fehlt");
    }

    @Test
    void reportsDownOnAnErrorStatus() {
        String baseUrl = startServer(500, "{}");

        HealthCheck result = new OllamaModelHealthCheck(baseUrl, "qwen3:8b").check();

        assertThat(result.healthy()).isFalse();
        assertThat(result.detail()).isEqualTo("Ollama antwortet mit HTTP 500");
    }

    @Test
    void reportsDownWhenOllamaIsNotReachable() {
        String baseUrl = startServer(200, "{\"models\":[]}");
        server.stop(0);
        server = null;

        HealthCheck result = new OllamaModelHealthCheck(baseUrl, "qwen3:8b").check();

        assertThat(result.healthy()).isFalse();
        assertThat(result.detail()).startsWith("Ollama nicht erreichbar: ").doesNotEndWith("null");
    }

    private String startServer(int status, String body) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            server.createContext("/api/tags", exchange -> {
                exchange.sendResponseHeaders(status, payload.length);
                exchange.getResponseBody().write(payload);
                exchange.close();
            });
            server.start();
            return "http://127.0.0.1:" + server.getAddress().getPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
