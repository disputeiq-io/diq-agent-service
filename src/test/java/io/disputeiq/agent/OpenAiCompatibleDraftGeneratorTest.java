package io.disputeiq.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.disputeiq.agent.application.AgentTriageGraphUseCase;
import io.disputeiq.agent.application.TriageCaseCommand;
import io.disputeiq.agent.domain.AgentCheckpointRepository;
import io.disputeiq.agent.domain.CitationRef;
import io.disputeiq.agent.domain.DraftGenerationRequest;
import io.disputeiq.agent.domain.DraftGenerationResult;
import io.disputeiq.agent.domain.RecommendationReview;
import io.disputeiq.agent.domain.TriageDecision;
import io.disputeiq.agent.domain.TriageRecommendation;
import io.disputeiq.agent.infrastructure.LlmProviderProperties;
import io.disputeiq.agent.infrastructure.OpenAiCompatibleDraftGenerator;
import io.disputeiq.agent.infrastructure.RestClientKnowledgeRetrievalAdapter;
import io.disputeiq.platform.ai.GroundednessJudge;
import io.disputeiq.platform.ai.TenantTokenBudget;
import io.disputeiq.platform.privacy.PiiRedactor;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleDraftGeneratorTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void returnsEmptyWhenProviderIsDeterministicOrBlank() throws IOException {
        AtomicInteger callCount = new AtomicInteger();
        startServer(
                "/v1/chat/completions",
                200,
                "{\"choices\":[{\"message\":{\"content\":\"[RULE-CN-10.4-CE30]\"}}]}",
                new AtomicReference<>(),
                new AtomicReference<>(),
                callCount);

        PiiRedactor redactor = new PiiRedactor();
        OpenAiCompatibleDraftGenerator generator =
                new OpenAiCompatibleDraftGenerator(
                        new LlmProviderProperties(
                                "deterministic", baseUrl(), "gpt-4o-mini", "sk-test", 5),
                        redactor,
                        new GroundednessJudge(redactor),
                        new ObjectMapper());

        Optional<DraftGenerationResult> result = generator.generateDraft(sampleRequest());
        assertThat(result).isEmpty();
        assertThat(callCount.get()).isZero();
    }

    @Test
    void redactsPiiBeforeOutboundOpenAiCallAndReturnsCitedDraft() throws IOException {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicInteger callCount = new AtomicInteger();
        String llmDraft =
                "Representment recommended under [RULE-CN-10.4-CE30] based on verified device fingerprint dfp_99281a.";
        String responseJson =
                new ObjectMapper()
                        .writeValueAsString(
                                java.util.Map.of(
                                        "choices",
                                        List.of(
                                                java.util.Map.of(
                                                        "message",
                                                        java.util.Map.of("content", llmDraft)))));
        startServer(
                "/v1/chat/completions", 200, responseJson, capturedBody, capturedAuth, callCount);

        PiiRedactor redactor = new PiiRedactor();
        OpenAiCompatibleDraftGenerator generator =
                new OpenAiCompatibleDraftGenerator(
                        new LlmProviderProperties("openai", baseUrl(), "gpt-4o-mini", "sk-test", 5),
                        redactor,
                        new GroundednessJudge(redactor),
                        new ObjectMapper());

        Optional<DraftGenerationResult> result = generator.generateDraft(sampleRequest());

        assertThat(callCount.get()).isEqualTo(1);
        assertThat(capturedAuth.get()).isEqualTo("Bearer sk-test");
        assertThat(capturedBody.get())
                .contains("gpt-4o-mini")
                .contains("RULE-CN-10.4-CE30")
                .contains("****-****-****-1111")
                .contains("[REDACTED_EMAIL]")
                .contains("[REDACTED_PHONE]")
                .doesNotContain("4111-1111-1111-1111")
                .doesNotContain("buyer@example.com")
                .doesNotContain("415-555-0199");

        assertThat(result).isPresent();
        assertThat(result.get().draftText()).isEqualTo(llmDraft);
        assertThat(result.get().providerUsed()).isEqualTo("openai");
    }

    @Test
    void redactsPiiBeforeOutboundOllamaCallAndReturnsCitedDraft() throws IOException {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicInteger callCount = new AtomicInteger();
        String llmDraft =
                "Representment under [RULE-CN-13.1-POD] supported by carrier delivery signature.";
        String responseJson =
                new ObjectMapper()
                        .writeValueAsString(
                                java.util.Map.of(
                                        "message",
                                        java.util.Map.of(
                                                "role", "assistant", "content", llmDraft)));
        startServer("/api/chat", 200, responseJson, capturedBody, capturedAuth, callCount);

        PiiRedactor redactor = new PiiRedactor();
        OpenAiCompatibleDraftGenerator generator =
                new OpenAiCompatibleDraftGenerator(
                        new LlmProviderProperties("ollama", baseUrl(), "llama3.2", "", 5),
                        redactor,
                        new GroundednessJudge(redactor),
                        new ObjectMapper());

        DraftGenerationRequest req =
                new DraftGenerationRequest(
                        "CN-POD-101",
                        "13.1-MERCHANDISE-NOT-RECEIVED",
                        "$129.00 USD",
                        "Nordic Retail",
                        TriageDecision.RECOMMEND_REPRESENTMENT,
                        "Card 4111-1111-1111-1111 parcel missing for buyer@example.com",
                        List.of("Signed carrier POD delivered to buyer@example.com"),
                        List.of(),
                        List.of(
                                new CitationRef(
                                        "RULE-CN-13.1-POD",
                                        "Reason Code 13.1 POD",
                                        "Carrier POD with signature.")));

        Optional<DraftGenerationResult> result = generator.generateDraft(req);

        assertThat(callCount.get()).isEqualTo(1);
        assertThat(capturedBody.get())
                .contains("llama3.2")
                .contains("\"stream\":false")
                .doesNotContain("4111-1111-1111-1111")
                .doesNotContain("buyer@example.com");
        assertThat(result).isPresent();
        assertThat(result.get().draftText()).isEqualTo(llmDraft);
        assertThat(result.get().providerUsed()).isEqualTo("ollama");
    }

    @Test
    void scrubsReasonCodeAmountAndCitationsBeforeOutboundLlmCall() throws IOException {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicInteger callCount = new AtomicInteger();
        String expectedRule = "RULE-CN-10.4-CE30";
        String llmDraft = "Draft grounded under [" + expectedRule + "] with no raw PII.";
        String responseJson =
                new ObjectMapper()
                        .writeValueAsString(
                                java.util.Map.of(
                                        "choices",
                                        List.of(
                                                java.util.Map.of(
                                                        "message",
                                                        java.util.Map.of("content", llmDraft)))));
        startServer(
                "/v1/chat/completions", 200, responseJson, capturedBody, capturedAuth, callCount);

        PiiRedactor redactor = new PiiRedactor();
        OpenAiCompatibleDraftGenerator generator =
                new OpenAiCompatibleDraftGenerator(
                        new LlmProviderProperties("openai", baseUrl(), "gpt-4o-mini", "sk-test", 5),
                        redactor,
                        new GroundednessJudge(redactor),
                        new ObjectMapper());

        DraftGenerationRequest req =
                new DraftGenerationRequest(
                        "CN-4111-1111-1111-1111",
                        "10.4-buyer@example.com-4111-1111-1111-1111",
                        "$485.00 USD (415-555-0199)",
                        "CloudScale",
                        TriageDecision.RECOMMEND_REPRESENTMENT,
                        "Claim summary",
                        List.of("Evidence summary"),
                        List.of(),
                        List.of(
                                new CitationRef(
                                        expectedRule,
                                        "Rule title for buyer@example.com",
                                        "Snippet"),
                                new CitationRef(
                                        "RULE-4111-1111-1111-1111",
                                        "Leak in ruleCode 415-555-0199",
                                        "Snippet")));

        Optional<DraftGenerationResult> result = generator.generateDraft(req);

        assertThat(callCount.get()).isEqualTo(1);
        assertThat(capturedBody.get())
                .contains("****-****-****-1111")
                .contains("[REDACTED_EMAIL]")
                .contains("[REDACTED_PHONE]")
                .doesNotContain("4111-1111-1111-1111")
                .doesNotContain("buyer@example.com")
                .doesNotContain("415-555-0199");
        assertThat(result).isPresent();
        assertThat(result.get().draftText()).isEqualTo(llmDraft);
    }

    @Test
    void rejectsInvalidBaseUrlUriInProperties() {
        assertThatThrownBy(
                        () ->
                                new LlmProviderProperties(
                                        "openai", "not a valid uri", "gpt-4o-mini", "", 5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new LlmProviderProperties(
                                        "openai", "ftp://localhost:11434", "gpt-4o-mini", "", 5))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fallsBackSafelyOnHttp500UngroundedReplyOrPiiLeakInUseCase() throws IOException {
        AtomicInteger callCount = new AtomicInteger();
        AtomicReference<String> mode = new AtomicReference<>("HTTP_500");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/v1/chat/completions",
                exchange -> {
                    callCount.incrementAndGet();
                    exchange.getRequestBody().readAllBytes();
                    String currentMode = mode.get();
                    if ("HTTP_500".equals(currentMode)) {
                        byte[] err =
                                "{\"error\":\"upstream failure\"}".getBytes(StandardCharsets.UTF_8);
                        exchange.sendResponseHeaders(500, err.length);
                        try (OutputStream os = exchange.getResponseBody()) {
                            os.write(err);
                        }
                        return;
                    }
                    String content =
                            switch (currentMode) {
                                case "NO_CITATION" ->
                                        "Draft without any policy citation code at all.";
                                case "HALLUCINATED_CITATION" ->
                                        "Draft citing [RULE-CN-99.9-FAKE] which was not retrieved.";
                                case "PII_LEAK" ->
                                        "Draft under [RULE-CN-10.4-CE30] for 4111-1111-1111-1111 and buyer@example.com.";
                                case "VALID" ->
                                        "LLM Representment under [RULE-CN-10.4-CE30]: Two prior undisputed transactions match device dfp_99281a.";
                                default -> "";
                            };
                    byte[] body =
                            new ObjectMapper()
                                    .writeValueAsBytes(
                                            java.util.Map.of(
                                                    "choices",
                                                    List.of(
                                                            java.util.Map.of(
                                                                    "message",
                                                                    java.util.Map.of(
                                                                            "content", content)))));
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(body);
                    }
                });
        server.start();

        PiiRedactor redactor = new PiiRedactor();
        GroundednessJudge judge = new GroundednessJudge(redactor);
        OpenAiCompatibleDraftGenerator generator =
                new OpenAiCompatibleDraftGenerator(
                        new LlmProviderProperties("openai", baseUrl(), "gpt-4o-mini", "sk-test", 5),
                        redactor,
                        judge,
                        new ObjectMapper());
        AgentTriageGraphUseCase useCase =
                new AgentTriageGraphUseCase(
                        (tenantId, query, reasonCode, topK) ->
                                RestClientKnowledgeRetrievalAdapter.fallbackForReasonCode(
                                        reasonCode),
                        inMemoryRepo(),
                        redactor,
                        judge,
                        new TenantTokenBudget(100_000),
                        Clock.fixed(Instant.parse("2026-12-09T12:00:00Z"), ZoneOffset.UTC),
                        generator);

        TenantContext.runWith(
                TenantId.random(),
                () -> {
                    TriageCaseCommand cmd =
                            new TriageCaseCommand(
                                    UUID.randomUUID(),
                                    "CN-CASE-500",
                                    "10.4-CARD-ABSENT-FRAUD",
                                    48500L,
                                    "USD",
                                    "CloudScale Hosting",
                                    "Card 4111-1111-1111-1111 disputed by buyer@example.com",
                                    2,
                                    List.of("Device dfp_99281a matched prior undisputed order."));

                    for (String badMode :
                            List.of(
                                    "HTTP_500",
                                    "NO_CITATION",
                                    "HALLUCINATED_CITATION",
                                    "PII_LEAK")) {
                        mode.set(badMode);
                        TriageRecommendation rec = useCase.executeTriage(cmd);
                        assertThat(rec.groundednessScore()).isEqualTo(1.0d);
                        assertThat(rec.citationPrecision()).isEqualTo(1.0d);
                        assertThat(rec.representmentDraft())
                                .contains("[RULE-CN-10.4-CE30]")
                                .contains("Representment Drafted under [RULE-CN-10.4-CE30]")
                                .doesNotContain("4111-1111-1111-1111")
                                .doesNotContain("buyer@example.com");
                    }

                    mode.set("VALID");
                    TriageRecommendation llmRec = useCase.executeTriage(cmd);
                    assertThat(llmRec.groundednessScore()).isEqualTo(1.0d);
                    assertThat(llmRec.citationPrecision()).isEqualTo(1.0d);
                    assertThat(llmRec.representmentDraft())
                            .isEqualTo(
                                    "LLM Representment under [RULE-CN-10.4-CE30]: Two prior undisputed transactions match device dfp_99281a.");
                });
        assertThat(callCount.get()).isEqualTo(5);
    }

    private void startServer(
            String path,
            int status,
            String responseJson,
            AtomicReference<String> capturedBody,
            AtomicReference<String> capturedAuth,
            AtomicInteger callCount)
            throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                path,
                exchange -> {
                    callCount.incrementAndGet();
                    capturedBody.set(
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    StandardCharsets.UTF_8));
                    capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                    byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, bytes.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(bytes);
                    }
                });
        server.start();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static DraftGenerationRequest sampleRequest() {
        return new DraftGenerationRequest(
                "CN-104-001",
                "10.4-CARD-ABSENT-FRAUD",
                "$485.00 USD",
                "CloudScale Hosting",
                TriageDecision.RECOMMEND_REPRESENTMENT,
                "Card 4111-1111-1111-1111 disputed by buyer@example.com phone 415-555-0199.",
                List.of("Device dfp_99281a matched for 4111-1111-1111-1111 and buyer@example.com."),
                List.of(),
                List.of(
                        new CitationRef(
                                "RULE-CN-10.4-CE30",
                                "Reason Code 10.4 CE 3.0",
                                "Requires two prior undisputed transactions.")));
    }

    private static AgentCheckpointRepository inMemoryRepo() {
        CopyOnWriteArrayList<TriageRecommendation> stored = new CopyOnWriteArrayList<>();
        return new AgentCheckpointRepository() {
            @Override
            public TriageRecommendation saveRecommendationAndCheckpoints(
                    TriageRecommendation recommendation) {
                stored.add(recommendation);
                return recommendation;
            }

            @Override
            public List<TriageRecommendation> findByTenant(TenantId tenantId, UUID caseId) {
                return List.copyOf(stored);
            }

            @Override
            public List<TriageRecommendation> findReviewedByTenant(TenantId tenantId) {
                return List.of();
            }

            @Override
            public Optional<TriageRecommendation> findRecommendationById(
                    TenantId tenantId, UUID recommendationId) {
                return Optional.empty();
            }

            @Override
            public RecommendationReview saveReview(RecommendationReview review) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
