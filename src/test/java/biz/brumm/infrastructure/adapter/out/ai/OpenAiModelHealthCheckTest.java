package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.OpenAiProperties;
import biz.brumm.domain.model.HealthCheck;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiModelHealthCheckTest {

    private final List<String> authorizationHeaders = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void reportsTheEndpointAsHealthyAndSendsTheApiKey() {
        String baseUrl = startServer(200, """
                {"data":[{"id":"gpt-4o-mini"},{"id":"text-embedding-3-small"}]}""");

        HealthCheck result = new OpenAiModelHealthCheck(
                new OpenAiProperties(baseUrl, "test-key", "gpt-4o-mini")).check();

        assertThat(result.component()).isEqualTo("model");
        assertThat(result.healthy()).isTrue();
        assertThat(result.detail()).contains("2 gemeldet");
        assertThat(authorizationHeaders).containsExactly("Bearer test-key");
    }

    @Test
    void reportsDownOnAnUnauthorizedResponse() {
        String baseUrl = startServer(401, "{}");

        HealthCheck result = new OpenAiModelHealthCheck(
                new OpenAiProperties(baseUrl, "wrong-key", "gpt-4o-mini")).check();

        assertThat(result.healthy()).isFalse();
        assertThat(result.detail()).isEqualTo("Modell-Endpunkt antwortet mit HTTP 401");
    }

    @Test
    void sendsNoAuthorizationHeaderWithoutAnApiKey() {
        String baseUrl = startServer(200, "{}");

        HealthCheck result = new OpenAiModelHealthCheck(
                new OpenAiProperties(baseUrl, "", "gpt-4o-mini")).check();

        assertThat(result.healthy()).isTrue();
        assertThat(authorizationHeaders).isEmpty();
    }

    @Test
    void reportsDownWhenTheEndpointIsNotReachable() {
        String baseUrl = startServer(200, "{}");
        server.stop(0);
        server = null;

        HealthCheck result = new OpenAiModelHealthCheck(
                new OpenAiProperties(baseUrl, "test-key", "gpt-4o-mini")).check();

        assertThat(result.healthy()).isFalse();
        assertThat(result.detail()).startsWith("Modell-Endpunkt nicht erreichbar: ").doesNotEndWith("null");
    }

    private String startServer(int status, String body) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            server.createContext("/v1/models", exchange -> {
                String authorization = exchange.getRequestHeaders().getFirst("Authorization");
                if (authorization != null) {
                    authorizationHeaders.add(authorization);
                }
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
