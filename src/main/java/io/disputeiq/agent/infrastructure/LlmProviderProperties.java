package io.disputeiq.agent.infrastructure;

import java.net.URI;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Typed configuration for optional OpenAI or Ollama draft generation. */
@ConfigurationProperties(prefix = "diq.ai")
public record LlmProviderProperties(
        String provider, String baseUrl, String model, String apiKey, int timeoutSeconds) {

    public LlmProviderProperties {
        if (provider == null || provider.isBlank()) {
            provider = "deterministic";
        }
        baseUrl = validateBaseUrl(baseUrl);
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

    private static String validateBaseUrl(String rawBaseUrl) {
        if (rawBaseUrl == null || rawBaseUrl.isBlank()) {
            return "http://localhost:11434";
        }
        String stripped = rawBaseUrl.strip();
        URI parsed = URI.create(stripped);
        String scheme =
                parsed.getScheme() == null ? "" : parsed.getScheme().toLowerCase(Locale.ROOT);
        if ((!"http".equals(scheme) && !"https".equals(scheme)) || parsed.getHost() == null) {
            throw new IllegalArgumentException(
                    "diq.ai.base-url must be a valid http(s) URI with a host");
        }
        return stripped;
    }
}
