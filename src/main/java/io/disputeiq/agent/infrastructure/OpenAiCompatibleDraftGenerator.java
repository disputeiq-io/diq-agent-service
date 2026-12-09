package io.disputeiq.agent.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.disputeiq.agent.domain.CitationRef;
import io.disputeiq.agent.domain.DraftGenerationPort;
import io.disputeiq.agent.domain.DraftGenerationRequest;
import io.disputeiq.agent.domain.DraftGenerationResult;
import io.disputeiq.platform.ai.GroundednessJudge;
import io.disputeiq.platform.privacy.PiiRedactor;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Optional OpenAI/Ollama LLM adapter that redacts all PAN/PII tokens prior to outbound HTTP calls
 * and verifies groundedness + egress PII safety on the response before accepting a draft.
 */
@Component
public class OpenAiCompatibleDraftGenerator implements DraftGenerationPort {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleDraftGenerator.class);
    private static final String SYSTEM_PROMPT =
            "You are a card-network dispute representment assistant. Draft a concise, objective analysis grounded strictly in the provided [RULE-*] citations. Cite at least one provided [RULE-...] code verbatim in square brackets, and never emit raw card PANs, emails, or phone numbers.";

    private final LlmProviderProperties properties;
    private final PiiRedactor piiRedactor;
    private final GroundednessJudge groundednessJudge;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OpenAiCompatibleDraftGenerator(
            LlmProviderProperties properties,
            PiiRedactor piiRedactor,
            GroundednessJudge groundednessJudge,
            ObjectMapper objectMapper) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.piiRedactor = Objects.requireNonNull(piiRedactor, "piiRedactor must not be null");
        this.groundednessJudge =
                Objects.requireNonNull(groundednessJudge, "groundednessJudge must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        Duration timeout = Duration.ofSeconds(properties.timeoutSeconds());
        this.httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    @Override
    public Optional<DraftGenerationResult> generateDraft(DraftGenerationRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        String provider = resolveProvider();
        if (provider == null) {
            return Optional.empty();
        }
        if (request.citations().isEmpty()) {
            return Optional.empty();
        }

        try {
            String requestJson = buildPayloadJson(provider, request);
            String responseBody = sendChatRequest(provider, requestJson);
            if (responseBody == null) {
                return Optional.empty();
            }
            String content = extractContent(provider, responseBody);
            if (content == null || content.isBlank()) {
                return Optional.empty();
            }
            Set<String> allowedRules =
                    request.citations().stream()
                            .map(CitationRef::ruleCode)
                            .collect(Collectors.toSet());
            if (!isValidAndGrounded(content, allowedRules)) {
                return Optional.empty();
            }
            return Optional.of(new DraftGenerationResult(content.strip(), provider));
        } catch (IOException ex) {
            log.warn("LLM draft request failed for provider={}: {}", provider, ex.getMessage());
            return Optional.empty();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("LLM draft request interrupted for provider={}", provider);
            return Optional.empty();
        } catch (RuntimeException ex) {
            log.warn("LLM draft processing failed for provider={}: {}", provider, ex.getMessage());
            return Optional.empty();
        }
    }

    private String resolveProvider() {
        String normalized = properties.provider().strip().toLowerCase(Locale.ROOT);
        if ("openai".equals(normalized) || "ollama".equals(normalized)) {
            return normalized;
        }
        return null;
    }

    private String buildPayloadJson(String provider, DraftGenerationRequest request)
            throws IOException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", properties.model());
        if ("ollama".equals(provider)) {
            payload.put("stream", false);
        } else {
            payload.put("temperature", 0.2d);
        }
        payload.put(
                "messages",
                List.of(
                        Map.of("role", "system", "content", SYSTEM_PROMPT),
                        Map.of("role", "user", "content", buildUserPrompt(request))));
        return objectMapper.writeValueAsString(payload);
    }

    private String buildUserPrompt(DraftGenerationRequest request) {
        String safeRef = piiRedactor.redact(request.caseReference()).redactedText();
        String safeMerchant = piiRedactor.redact(request.merchantName()).redactedText();
        String safeClaim = piiRedactor.redact(request.cardholderClaim()).redactedText();
        String safeEvidence =
                request.evidenceSummaries().stream()
                        .map(item -> piiRedactor.redact(item).redactedText())
                        .collect(Collectors.joining(" | "));
        String safeGaps =
                request.evidenceGaps().stream()
                        .map(gap -> piiRedactor.redact(gap).redactedText())
                        .collect(Collectors.joining("; "));
        String citationsText =
                request.citations().stream()
                        .map(
                                c ->
                                        "["
                                                + c.ruleCode()
                                                + "] "
                                                + piiRedactor.redact(c.title()).redactedText()
                                                + ": "
                                                + piiRedactor.redact(c.snippet()).redactedText())
                        .collect(Collectors.joining("\n"));

        return "Case: "
                + safeRef
                + "\nReason Code: "
                + request.reasonCode()
                + "\nAmount: "
                + request.formattedAmount()
                + "\nMerchant: "
                + safeMerchant
                + "\nTarget Decision: "
                + request.decision().name()
                + "\nClaim: "
                + safeClaim
                + "\nEvidence: "
                + safeEvidence
                + "\nEvidence Gaps: "
                + safeGaps
                + "\nAllowed Citations:\n"
                + citationsText;
    }

    private String sendChatRequest(String provider, String jsonBody)
            throws IOException, InterruptedException {
        String base = properties.baseUrl().strip().replaceAll("/+$", "");
        String path = "ollama".equals(provider) ? "/api/chat" : "/v1/chat/completions";
        HttpRequest.Builder reqBuilder =
                HttpRequest.newBuilder()
                        .uri(URI.create(base + path))
                        .timeout(Duration.ofSeconds(properties.timeoutSeconds()))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(jsonBody));
        if (!properties.apiKey().isBlank()) {
            reqBuilder.header("Authorization", "Bearer " + properties.apiKey().strip());
        }
        HttpResponse<String> response =
                httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            log.warn(
                    "LLM endpoint returned non-2xx status={} for provider={}",
                    response.statusCode(),
                    provider);
            return null;
        }
        return response.body();
    }

    private String extractContent(String provider, String responseBody) throws IOException {
        JsonNode root = objectMapper.readTree(responseBody);
        if ("ollama".equals(provider)) {
            return root.path("message").path("content").asText(null);
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            return null;
        }
        return choices.get(0).path("message").path("content").asText(null);
    }

    private boolean isValidAndGrounded(String content, Set<String> allowedRules) {
        if (piiRedactor.redact(content).totalRedactions() > 0) {
            log.warn("Rejected LLM draft containing unredacted PII");
            return false;
        }
        GroundednessJudge.Judgment judgment = groundednessJudge.evaluate(content, allowedRules);
        if (!judgment.passed()) {
            log.warn(
                    "Rejected ungrounded LLM draft verified={} hallucinated={}",
                    judgment.verifiedCitations().size(),
                    judgment.hallucinatedCitations().size());
            return false;
        }
        return true;
    }
}
