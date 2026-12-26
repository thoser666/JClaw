package biz.brumm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Objects;

/**
 * Kompatible Fallback-Modelle fuer den aktiven Provider ({@code jclaw.ai.fallback.*}, P4-32).
 * <p>
 * Die Modelle werden nur verwendet, wenn der Provider eine erschoepfte Quota meldet. Die Liste
 * gilt fuer den aktiven Provider: bei Ollama sind es Ollama-Modellnamen, bei
 * {@code jclaw.ai.provider=openai} Modellnamen desselben OpenAI-kompatiblen Endpunkts. Eine
 * leere Liste deaktiviert den Fallback (Deny-by-Default).
 */
@ConfigurationProperties(prefix = "jclaw.ai.fallback")
public record AiFallbackProperties(List<String> models) {

    public AiFallbackProperties {
        if (models == null) {
            models = List.of();
        }
        models = models.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(model -> !model.isEmpty())
                .toList();
    }

    public static AiFallbackProperties defaults() {
        return new AiFallbackProperties(List.of());
    }
}
