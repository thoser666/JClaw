package biz.brumm.infrastructure.adapter.out.ai;

import biz.brumm.config.AiRetryProperties;
import biz.brumm.config.OpenAiProperties;
import biz.brumm.domain.model.AgentCommand;
import biz.brumm.domain.model.AgentResponse;
import biz.brumm.domain.port.out.ToolPolicy;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OpenAiCompatibleAiAdapterTest {

    private static final String ANSWER_BODY =
            "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Hallo von OpenAI\"},"
                    + "\"finish_reason\":\"stop\"}]}";

    @Test
    void executeReturnsContentFromOpenAiEndpoint() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = startServer(requests, 200, ANSWER_BODY);

        AgentResponse response = adapter(server, noRetry())
                .execute(new AgentCommand("Hi", null), "System", 3);

        assertThat(response.content()).isEqualTo("Hallo von OpenAI");
        assertThat(requests).hasValue(1);
        server.stop(0);
    }

    @Test
    void retriesAServerErrorAndReturnsTheAnswer() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = startServer(requests, 503, "{\"error\":\"model loading\"}", 200, ANSWER_BODY);

        AgentResponse response = adapter(server, withRetry())
                .execute(new AgentCommand("Hi", null), "System", 3);

        assertThat(response.content()).isEqualTo("Hallo von OpenAI");
        assertThat(requests).hasValue(2);
        server.stop(0);
    }

    @Test
    void doesNotRetryAClientError() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = startServer(requests, 401, "{\"error\":\"invalid api key\"}");

        AgentResponse response = adapter(server, withRetry())
                .execute(new AgentCommand("Hi", null), "System", 3);

        assertThat(response.content()).startsWith("Fehler: OpenAI HTTP 401");
        assertThat(requests).hasValue(1);
        server.stop(0);
    }

    @Test
    void givesUpAfterTheConfiguredAttemptsWhenTheEndpointKeepsFailing() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = startServer(requests, 500, "{\"error\":\"kaputt\"}");

        AgentResponse response = adapter(server, withRetry())
                .execute(new AgentCommand("Hi", null), "System", 3);

        assertThat(response.content()).startsWith("Fehler: OpenAI HTTP 500");
        assertThat(requests).hasValue(3);
        server.stop(0);
    }

    private static OpenAiCompatibleAiAdapter adapter(HttpServer server, ModelCallRetry retry) {
        OpenAiProperties properties = new OpenAiProperties(
                "http://localhost:" + server.getAddress().getPort(), "test-key", "gpt-test");
        ToolPolicy policy = name -> true;
        org.springframework.ai.chat.memory.ChatMemory memory = mock(org.springframework.ai.chat.memory.ChatMemory.class);
        when(memory.get(org.mockito.ArgumentMatchers.anyString())).thenReturn(java.util.List.of());
        return new OpenAiCompatibleAiAdapter(
                properties, java.util.List.of(), mock(org.springframework.beans.factory.ObjectProvider.class),
                memory, policy,
                mock(org.springframework.beans.factory.ObjectProvider.class),
                mock(org.springframework.beans.factory.ObjectProvider.class),
                mock(org.springframework.beans.factory.ObjectProvider.class),
                mock(org.springframework.beans.factory.ObjectProvider.class),
                retry);
    }

    private static ModelCallRetry noRetry() {
        return new ModelCallRetry(new AiRetryProperties(1, Duration.ZERO));
    }

    private static ModelCallRetry withRetry() {
        return new ModelCallRetry(new AiRetryProperties(3, Duration.ZERO));
    }

    /**
     * Startet einen Server, der die angegebenen Antworten der Reihe nach liefert; nach der
     * letzten Antwort wiederholt er sie. Jede Anfrage wird gezaehlt.
     */
    private static HttpServer startServer(AtomicInteger requests, Object... statusAndBody) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v1/chat/completions", exchange -> {
                int index = Math.min(requests.getAndIncrement(), statusAndBody.length / 2 - 1);
                int status = (Integer) statusAndBody[index * 2];
                byte[] bytes = ((String) statusAndBody[index * 2 + 1]).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
