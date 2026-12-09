package io.disputeiq.agent.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Typed configuration for optional OpenAI or Ollama draft generation. */
@ConfigurationProperties(prefix = "diq.ai")
public record LlmProviderProperties(
        String provider, String baseUrl, String model, String apiKey, int timeoutSeconds) {

    public LlmProviderProperties {
        if (provider == null || provider.isBlank()) {
            provider = "deterministic";
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "http://localhost:11434";
        }
        if (model == null || model.isBlank()) {
            model = "llama3.2";
        }
        if (apiKey == null) {
            apiKey = "";
        }
        if (timeoutSeconds <= 0) {
            timeoutSeconds = 10;
        }
    }
}
