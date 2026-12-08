package io.disputeiq.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.disputeiq.agent.api.AgentAnalyticsResponse;
import io.disputeiq.agent.api.AgentTriageResponse;
import io.disputeiq.agent.api.CaseCopilotRequest;
import io.disputeiq.agent.api.EvalCandidateExportResponse;
import io.disputeiq.agent.api.FeedbackCandidateListResponse;
import io.disputeiq.agent.api.FeedbackCandidateResponse;
import io.disputeiq.agent.api.RecommendationListResponse;
import io.disputeiq.agent.api.RecommendationReviewResponse;
import io.disputeiq.agent.api.RecordReviewRequest;
import io.disputeiq.agent.api.RunEvalsRequest;
import io.disputeiq.agent.api.TriageCaseRequest;
import io.disputeiq.agent.domain.AnalystFeedbackAction;
import io.disputeiq.agent.domain.CitationRef;
import io.disputeiq.agent.domain.EvalSuiteReport;
import io.disputeiq.agent.domain.GoldenEvalCandidate;
import io.disputeiq.agent.domain.ReviewTargetState;
import io.disputeiq.agent.domain.TriageDecision;
import io.disputeiq.agent.infrastructure.RestClientKnowledgeRetrievalAdapter;
import io.disputeiq.platform.tenancy.TenantId;
import io.disputeiq.platform.web.CorrelationHeaders;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AgentControllerIntegrationTest {

    private static HttpServer knowledgeServer;

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private JdbcClient jdbcClient;

    @BeforeAll
    static void startMockKnowledgeService() throws IOException {
        knowledgeServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        knowledgeServer.createContext(
                "/api/v1/knowledge/search",
                exchange -> {
                    String reqBody =
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    StandardCharsets.UTF_8);
                    String matchedCode = extractReasonCode(reqBody);
                    CitationRef ref =
                            RestClientKnowledgeRetrievalAdapter.fallbackForReasonCode(matchedCode)
                                    .get(0);
                    String json =
                            String.format(
                                    """
                                    {
                                      "items": [
                                        {
                                          "ruleCode": "%s",
                                          "title": "%s",
                                          "content": "%s"
                                        }
                                      ]
                                    }
                                    """,
                                    ref.ruleCode(), ref.title(), ref.snippet());
                    byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, bytes.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(bytes);
                    }
                });
        knowledgeServer.start();
    }

    @AfterAll
    static void stopMockKnowledgeService() {
        if (knowledgeServer != null) {
            knowledgeServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void registerKnowledgeUrl(DynamicPropertyRegistry registry) {
        registry.add(
                "diq.agent.knowledge-service-url",
                () -> "http://127.0.0.1:" + knowledgeServer.getAddress().getPort());
    }

    @Test
    void runsStatefulGraphPersistsCheckpointsAndOutboxScrubsPiiAndIsolatesTenants() {
        TenantId alpha = TenantId.random();
        TenantId beta = TenantId.random();
        UUID caseId = UUID.randomUUID();

        TriageCaseRequest request =
                new TriageCaseRequest(
                        caseId,
                        "VROL-AGENT-9042",
                        "10.4-CARD-ABSENT-FRAUD",
                        48500L,
                        "USD",
                        "CloudScale Hosting Co",
                        "Unauthorized charge on card 4111-1111-1111-1111 by alice@alpha.example.",
                        2,
                        List.of(
                                "Receipt matched device fingerprint dfp_99281a for card 4111-1111-1111-1111."));

        ResponseEntity<AgentTriageResponse> triaged =
                restTemplate.exchange(
                        "/api/v1/agent/triage",
                        HttpMethod.POST,
                        withTenant(alpha, request),
                        AgentTriageResponse.class);
        assertThat(triaged.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(triaged.getBody()).isNotNull();
        assertThat(triaged.getBody().decision()).isEqualTo(TriageDecision.RECOMMEND_REPRESENTMENT);
        assertThat(triaged.getBody().groundednessScore()).isEqualTo(1.0d);
        assertThat(triaged.getBody().citationPrecision()).isEqualTo(1.0d);
        assertThat(triaged.getBody().stepTraces()).hasSize(6);
        assertThat(triaged.getBody().citations())
                .extracting(c -> c.ruleCode())
                .contains("RULE-VISA-10.4-CE30");
        assertThat(triaged.getBody().representmentDraft())
                .contains("[RULE-VISA-10.4-CE30]")
                .doesNotContain("4111-1111-1111-1111")
                .doesNotContain("alice@alpha.example");

        Integer ckptCount =
                jdbcClient
                        .sql(
                                "SELECT COUNT(*) FROM agent_run_checkpoint WHERE tenant_id = :tenantId AND case_id = :caseId")
                        .param("tenantId", alpha.value())
                        .param("caseId", caseId)
                        .query(Integer.class)
                        .single();
        assertThat(ckptCount).isEqualTo(6);

        Integer outboxCount =
                jdbcClient
                        .sql(
                                "SELECT COUNT(*) FROM outbox_event WHERE tenant_id = :tenantId AND aggregate_id = :caseId")
                        .param("tenantId", alpha.value())
                        .param("caseId", caseId.toString())
                        .query(Integer.class)
                        .single();
        assertThat(outboxCount).isEqualTo(2);

        ResponseEntity<RecommendationListResponse> alphaRecs =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations?caseId=" + caseId,
                        HttpMethod.GET,
                        withTenant(alpha, null),
                        RecommendationListResponse.class);
        assertThat(alphaRecs.getBody()).isNotNull();
        assertThat(alphaRecs.getBody().items()).hasSize(1);

        ResponseEntity<RecommendationListResponse> betaRecs =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations",
                        HttpMethod.GET,
                        withTenant(beta, null),
                        RecommendationListResponse.class);
        assertThat(betaRecs.getBody()).isNotNull();
        assertThat(betaRecs.getBody().items()).isEmpty();

        ResponseEntity<EvalSuiteReport> evalReport =
                restTemplate.exchange(
                        "/api/v1/agent/evals/run",
                        HttpMethod.POST,
                        withTenant(alpha, null),
                        EvalSuiteReport.class);
        assertThat(evalReport.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(evalReport.getBody()).isNotNull();
        assertThat(evalReport.getBody().passedGate()).isTrue();

        CaseCopilotRequest copilotRequest =
                new CaseCopilotRequest(
                        caseId,
                        "VROL-AGENT-9042",
                        "10.4-CARD-ABSENT-FRAUD",
                        48500L,
                        "USD",
                        "CloudScale Hosting Co",
                        "Card 4111-1111-1111-1111 disputed by alice@alpha.example.",
                        "What evidence is missing and which rulebook citations apply?",
                        List.of("Device fingerprint dfp_99281a verified across 2 prior charges."),
                        List.of());
        ResponseEntity<String> sseReply =
                restTemplate.exchange(
                        "/api/v1/agent/chat/stream",
                        HttpMethod.POST,
                        withTenant(alpha, copilotRequest),
                        String.class);
        assertThat(sseReply.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sseReply.getBody())
                .contains("event:citations")
                .contains("event:token")
                .contains("event:done")
                .contains("RULE-VISA-10.4-CE30")
                .doesNotContain("4111-1111-1111-1111")
                .doesNotContain("alice@alpha.example");
    }

    @Test
    void rejectsMissingTenantAndInvalidPayloads() {
        ResponseEntity<ProblemDetail> missingTenant =
                restTemplate.getForEntity("/api/v1/agent/recommendations", ProblemDetail.class);
        assertThat(missingTenant.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        HttpHeaders badHeaders = new HttpHeaders();
        badHeaders.set(CorrelationHeaders.TENANT_ID, "not-a-uuid");
        ResponseEntity<ProblemDetail> badTenant =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations",
                        HttpMethod.GET,
                        new HttpEntity<>(badHeaders),
                        ProblemDetail.class);
        assertThat(badTenant.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        TenantId tenant = TenantId.random();
        ResponseEntity<ProblemDetail> badReq =
                restTemplate.exchange(
                        "/api/v1/agent/triage",
                        HttpMethod.POST,
                        withTenant(
                                tenant,
                                new TriageCaseRequest(
                                        UUID.randomUUID(),
                                        null,
                                        " ",
                                        1000L,
                                        "USD",
                                        " ",
                                        null,
                                        0,
                                        null)),
                        ProblemDetail.class);
        assertThat(badReq.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void persistsAnalystReviewWithPiiScrubbingOutboxAndTenantIsolation() {
        TenantId alpha = TenantId.random();
        TenantId beta = TenantId.random();
        UUID caseId = UUID.randomUUID();

        ResponseEntity<AgentTriageResponse> triaged =
                restTemplate.exchange(
                        "/api/v1/agent/triage",
                        HttpMethod.POST,
                        withTenant(
                                alpha,
                                new TriageCaseRequest(
                                        caseId,
                                        "VROL-REVIEW-101",
                                        "10.4-CARD-ABSENT-FRAUD",
                                        48500L,
                                        "USD",
                                        "CloudScale Hosting Co",
                                        "Cardholder claims unauthorized transaction.",
                                        2,
                                        List.of("Device fingerprint dfp_1122 matched."))),
                        AgentTriageResponse.class);
        assertThat(triaged.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(triaged.getBody()).isNotNull();
        UUID recId = triaged.getBody().recommendationId();
        String originalDraft = triaged.getBody().representmentDraft().strip();

        ResponseEntity<RecommendationReviewResponse> editedResp =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations/" + recId + "/review",
                        HttpMethod.POST,
                        withTenant(
                                alpha,
                                new RecordReviewRequest(
                                        ReviewTargetState.RESPONDED,
                                        "Edited draft with synthetic PAN 4111-1111-1111-1111 and alice@alpha.example",
                                        "analyst@alpha.example")),
                        RecommendationReviewResponse.class);
        assertThat(editedResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        RecommendationReviewResponse editedBody = editedResp.getBody();
        assertThat(editedBody).isNotNull();
        String expectedCleanFinal =
                "Edited draft with synthetic PAN ****-****-****-1111 and [REDACTED_EMAIL]";
        assertThat(editedBody.action()).isEqualTo(AnalystFeedbackAction.EDITED_BY_ANALYST);
        assertThat(editedBody.targetState()).isEqualTo(ReviewTargetState.RESPONDED);
        assertThat(editedBody.wasEdited()).isTrue();
        assertThat(editedBody.finalDraft())
                .isEqualTo(expectedCleanFinal)
                .doesNotContain("4111-1111-1111-1111")
                .doesNotContain("alice@alpha.example");
        assertThat(editedBody.charDelta())
                .isEqualTo(expectedCleanFinal.length() - originalDraft.length());
        assertThat(editedBody.reviewerId()).isEqualTo("analyst@alpha.example");
        assertThat(editedBody.submittedAt()).isNotNull();

        Integer reviewedOutboxCount =
                jdbcClient
                        .sql(
                                """
                                SELECT COUNT(*)
                                  FROM outbox_event
                                 WHERE tenant_id = :tenantId
                                   AND topic = 'ai.recommendation.reviewed.v1'
                                   AND aggregate_id = :caseId
                                """)
                        .param("tenantId", alpha.value())
                        .param("caseId", caseId.toString())
                        .query(Integer.class)
                        .single();
        assertThat(reviewedOutboxCount).isEqualTo(1);

        ResponseEntity<RecommendationListResponse> listResp =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations?caseId=" + caseId,
                        HttpMethod.GET,
                        withTenant(alpha, null),
                        RecommendationListResponse.class);
        assertThat(listResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listResp.getBody()).isNotNull();
        RecommendationReviewResponse hydratedReview =
                listResp.getBody().items().get(0).analystReview();
        assertThat(hydratedReview).isNotNull();
        assertThat(hydratedReview.action()).isEqualTo(AnalystFeedbackAction.EDITED_BY_ANALYST);
        assertThat(hydratedReview.targetState()).isEqualTo(ReviewTargetState.RESPONDED);
        assertThat(hydratedReview.finalDraft()).isEqualTo(expectedCleanFinal);
        assertThat(hydratedReview.wasEdited()).isTrue();
        assertThat(hydratedReview.charDelta())
                .isEqualTo(expectedCleanFinal.length() - originalDraft.length());
        assertThat(hydratedReview.reviewerId()).isEqualTo("analyst@alpha.example");
        assertThat(hydratedReview.submittedAt()).isNotNull();

        ResponseEntity<ProblemDetail> betaForbidden =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations/" + recId + "/review",
                        HttpMethod.POST,
                        withTenant(
                                beta,
                                new RecordReviewRequest(
                                        ReviewTargetState.RESPONDED,
                                        "Cross-tenant attempt",
                                        "attacker@beta.example")),
                        ProblemDetail.class);
        assertThat(betaForbidden.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<ProblemDetail> blankDraft =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations/" + recId + "/review",
                        HttpMethod.POST,
                        withTenant(
                                alpha,
                                new RecordReviewRequest(
                                        ReviewTargetState.RESPONDED,
                                        "   ",
                                        "analyst@alpha.example")),
                        ProblemDetail.class);
        assertThat(blankDraft.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<ProblemDetail> oversizedReviewer =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations/" + recId + "/review",
                        HttpMethod.POST,
                        withTenant(
                                alpha,
                                new RecordReviewRequest(
                                        ReviewTargetState.RESPONDED,
                                        "Valid draft text",
                                        "a".repeat(129))),
                        ProblemDetail.class);
        assertThat(oversizedReviewer.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<RecommendationReviewResponse> acceptedAsIs =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations/" + recId + "/review",
                        HttpMethod.POST,
                        withTenant(
                                alpha,
                                new RecordReviewRequest(
                                        ReviewTargetState.RESPONDED, originalDraft, null)),
                        RecommendationReviewResponse.class);
        assertThat(acceptedAsIs.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(acceptedAsIs.getBody()).isNotNull();
        assertThat(acceptedAsIs.getBody().action()).isEqualTo(AnalystFeedbackAction.ACCEPTED_AS_IS);
        assertThat(acceptedAsIs.getBody().wasEdited()).isFalse();
        assertThat(acceptedAsIs.getBody().charDelta()).isZero();
        assertThat(acceptedAsIs.getBody().reviewerId()).isEqualTo("analyst@disputeiq.local");

        ResponseEntity<RecommendationReviewResponse> rejectedLiability =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations/" + recId + "/review",
                        HttpMethod.POST,
                        withTenant(
                                alpha,
                                new RecordReviewRequest(
                                        ReviewTargetState.ACCEPTED_LIABILITY,
                                        "Accepting liability after manual review.",
                                        "lead@alpha.example")),
                        RecommendationReviewResponse.class);
        assertThat(rejectedLiability.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(rejectedLiability.getBody()).isNotNull();
        assertThat(rejectedLiability.getBody().action())
                .isEqualTo(AnalystFeedbackAction.REJECTED_LIABILITY_ACCEPTED);
        assertThat(rejectedLiability.getBody().targetState())
                .isEqualTo(ReviewTargetState.ACCEPTED_LIABILITY);
    }

    @Test
    void returnsHitlFeedbackCandidatesExportsEvalCandidatesAugmentsEvalsAndComputesAnalytics() {
        TenantId alpha = TenantId.random();
        TenantId beta = TenantId.random();

        // Empty tenant analytics & candidates
        ResponseEntity<AgentAnalyticsResponse> emptyAnalytics =
                restTemplate.exchange(
                        "/api/v1/agent/analytics",
                        HttpMethod.GET,
                        withTenant(alpha, null),
                        AgentAnalyticsResponse.class);
        assertThat(emptyAnalytics.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(emptyAnalytics.getBody()).isNotNull();
        assertThat(emptyAnalytics.getBody().totalRecommendations()).isZero();
        assertThat(emptyAnalytics.getBody().totalReviews()).isZero();
        assertThat(emptyAnalytics.getBody().analystEditRate()).isZero();
        assertThat(emptyAnalytics.getBody().estimatedTokensConsumed()).isZero();

        // Triage 3 cases for alpha + 1 for beta
        AgentTriageResponse rec1 =
                triageCase(
                        alpha,
                        "VROL-HITL-1",
                        "10.4-CARD-ABSENT-FRAUD",
                        2,
                        List.of("Device fingerprint dfp_101 matched."));
        AgentTriageResponse rec2 =
                triageCase(
                        alpha,
                        "VROL-HITL-2",
                        "13.1-MERCHANDISE-NOT-RECEIVED",
                        1,
                        List.of("Signed carrier POD tracking confirmed."));
        AgentTriageResponse rec3 =
                triageCase(
                        alpha,
                        "VROL-HITL-3",
                        "12.6-DUPLICATE-PROCESSING",
                        1,
                        List.of("Duplicate settlement on same auth."));
        AgentTriageResponse betaRec =
                triageCase(
                        beta,
                        "VROL-BETA-1",
                        "10.4-CARD-ABSENT-FRAUD",
                        2,
                        List.of("Device fingerprint dfp_beta matched."));

        // Submit reviews for rec1 (edited), rec2 (accepted as-is), rec3 (accepted liability), and
        // betaRec
        submitReview(
                alpha,
                rec1.recommendationId(),
                ReviewTargetState.RESPONDED,
                "Edited rebuttal with PAN 4111-1111-1111-1111 and alice@alpha.example",
                "analyst1@alpha.example");
        // Simulate raw PII stored directly in DB to verify defensive re-scrubbing on read/export
        jdbcClient
                .sql(
                        "UPDATE recommendation_review SET final_draft = :raw WHERE tenant_id = :tenantId AND recommendation_id = :recId")
                .param(
                        "raw",
                        "Direct DB draft with PAN 4111-1111-1111-1111, bob@alpha.example, and 415-555-0199")
                .param("tenantId", alpha.value())
                .param("recId", rec1.recommendationId())
                .update();

        submitReview(
                alpha,
                rec2.recommendationId(),
                ReviewTargetState.RESPONDED,
                rec2.representmentDraft(),
                "analyst2@alpha.example");
        submitReview(
                alpha,
                rec3.recommendationId(),
                ReviewTargetState.ACCEPTED_LIABILITY,
                "Duplicate capture verified; accept liability.",
                "lead@alpha.example");
        submitReview(
                beta,
                betaRec.recommendationId(),
                ReviewTargetState.RESPONDED,
                "Beta tenant confidential draft with beta@beta.example",
                "analyst@beta.example");

        // 1. GET /api/v1/agent/feedback-candidates
        ResponseEntity<FeedbackCandidateListResponse> candidatesResp =
                restTemplate.exchange(
                        "/api/v1/agent/feedback-candidates",
                        HttpMethod.GET,
                        withTenant(alpha, null),
                        FeedbackCandidateListResponse.class);
        assertThat(candidatesResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(candidatesResp.getBody()).isNotNull();
        List<FeedbackCandidateResponse> candidates = candidatesResp.getBody().items();
        assertThat(candidates).hasSize(2);
        assertThat(candidates)
                .extracting(FeedbackCandidateResponse::recommendationId)
                .containsExactlyInAnyOrder(rec1.recommendationId(), rec2.recommendationId())
                .doesNotContain(rec3.recommendationId(), betaRec.recommendationId());
        FeedbackCandidateResponse editedCandidate =
                candidates.stream()
                        .filter(c -> c.recommendationId().equals(rec1.recommendationId()))
                        .findFirst()
                        .orElseThrow();
        assertThat(editedCandidate.caseId()).isEqualTo(rec1.caseId());
        assertThat(editedCandidate.reasonCode()).isEqualTo("10.4-CARD-ABSENT-FRAUD");
        assertThat(editedCandidate.action()).isEqualTo(AnalystFeedbackAction.EDITED_BY_ANALYST);
        assertThat(editedCandidate.suggestedRuleCode()).startsWith("PLAYBOOK-HITL-");
        assertThat(editedCandidate.suggestedTitle()).isNotBlank();
        assertThat(editedCandidate.scrubbedParagraph())
                .contains("****-****-****-1111")
                .contains("[REDACTED_EMAIL]")
                .contains("[REDACTED_PHONE]")
                .doesNotContain("4111-1111-1111-1111")
                .doesNotContain("bob@alpha.example")
                .doesNotContain("415-555-0199");
        assertThat(editedCandidate.submittedAt()).isNotNull();

        // 2. POST /api/v1/agent/evals/export-candidates
        ResponseEntity<EvalCandidateExportResponse> exportResp =
                restTemplate.exchange(
                        "/api/v1/agent/evals/export-candidates",
                        HttpMethod.POST,
                        withTenant(alpha, null),
                        EvalCandidateExportResponse.class);
        assertThat(exportResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(exportResp.getBody()).isNotNull();
        List<GoldenEvalCandidate> exported = exportResp.getBody().items();
        assertThat(exported).hasSize(3);
        assertThat(exported)
                .allSatisfy(
                        item -> {
                            assertThat(item.caseKey()).startsWith("HITL-");
                            assertThat(item.caseKey()).doesNotContain(rec1.caseId().toString());
                            assertThat(item.scrubbedDraft())
                                    .doesNotContain("4111-1111-1111-1111")
                                    .doesNotContain("bob@alpha.example")
                                    .doesNotContain("beta@beta.example");
                        });
        assertThat(exported)
                .extracting(GoldenEvalCandidate::reviewerAction)
                .containsExactlyInAnyOrder(
                        AnalystFeedbackAction.EDITED_BY_ANALYST,
                        AnalystFeedbackAction.ACCEPTED_AS_IS,
                        AnalystFeedbackAction.REJECTED_LIABILITY_ACCEPTED);

        // 3. GET /api/v1/agent/analytics (before evals/run mutates triage_recommendation)
        ResponseEntity<AgentAnalyticsResponse> analyticsResp =
                restTemplate.exchange(
                        "/api/v1/agent/analytics",
                        HttpMethod.GET,
                        withTenant(alpha, null),
                        AgentAnalyticsResponse.class);
        assertThat(analyticsResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        AgentAnalyticsResponse analytics = analyticsResp.getBody();
        assertThat(analytics).isNotNull();
        assertThat(analytics.totalRecommendations()).isEqualTo(3L);
        assertThat(analytics.totalReviews()).isEqualTo(3L);
        assertThat(analytics.acceptedAsIsCount()).isEqualTo(1L);
        assertThat(analytics.editedByAnalystCount()).isEqualTo(1L);
        assertThat(analytics.rejectedLiabilityCount()).isEqualTo(1L);
        assertThat(analytics.analystEditRate()).isEqualTo(1.0d / 3.0d);
        assertThat(analytics.averageGroundedness()).isEqualTo(1.0d);
        assertThat(analytics.averageCitationPrecision()).isEqualTo(1.0d);
        assertThat(analytics.averageConfidence()).isGreaterThan(0.9d);
        assertThat(analytics.estimatedTokensConsumed()).isEqualTo(3L * 450L);

        // 4. POST /api/v1/agent/evals/run with includeReviewedCases = false & true
        ResponseEntity<EvalSuiteReport> baselineEval =
                restTemplate.exchange(
                        "/api/v1/agent/evals/run",
                        HttpMethod.POST,
                        withTenant(alpha, new RunEvalsRequest(false)),
                        EvalSuiteReport.class);
        assertThat(baselineEval.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(baselineEval.getBody()).isNotNull();
        assertThat(baselineEval.getBody().totalCases()).isEqualTo(6);
        assertThat(baselineEval.getBody().passedGate()).isTrue();

        ResponseEntity<EvalSuiteReport> augmentedEval =
                restTemplate.exchange(
                        "/api/v1/agent/evals/run",
                        HttpMethod.POST,
                        withTenant(beta, new RunEvalsRequest(true)),
                        EvalSuiteReport.class);
        assertThat(augmentedEval.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(augmentedEval.getBody()).isNotNull();
        assertThat(augmentedEval.getBody().totalCases()).isEqualTo(7);
        assertThat(augmentedEval.getBody().passedGate()).isTrue();
        assertThat(augmentedEval.getBody().caseResults())
                .filteredOn(r -> r.caseKey().startsWith("HITL-"))
                .hasSize(1);
    }

    private AgentTriageResponse triageCase(
            TenantId tenantId,
            String externalRef,
            String reasonCode,
            int evidenceCount,
            List<String> summaries) {
        ResponseEntity<AgentTriageResponse> resp =
                restTemplate.exchange(
                        "/api/v1/agent/triage",
                        HttpMethod.POST,
                        withTenant(
                                tenantId,
                                new TriageCaseRequest(
                                        UUID.randomUUID(),
                                        externalRef,
                                        reasonCode,
                                        45000L,
                                        "USD",
                                        "Test Merchant",
                                        "Claim",
                                        evidenceCount,
                                        summaries)),
                        AgentTriageResponse.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(resp.getBody()).isNotNull();
        return resp.getBody();
    }

    private void submitReview(
            TenantId tenantId,
            UUID recommendationId,
            ReviewTargetState targetState,
            String finalDraft,
            String reviewerId) {
        ResponseEntity<RecommendationReviewResponse> resp =
                restTemplate.exchange(
                        "/api/v1/agent/recommendations/" + recommendationId + "/review",
                        HttpMethod.POST,
                        withTenant(
                                tenantId,
                                new RecordReviewRequest(targetState, finalDraft, reviewerId)),
                        RecommendationReviewResponse.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    private static String extractReasonCode(String reqBody) {
        for (String code :
                List.of(
                        "10.4-CARD-ABSENT-FRAUD",
                        "13.1-MERCHANDISE-NOT-RECEIVED",
                        "12.6-DUPLICATE-PROCESSING",
                        "13.7-CANCELLED-RECURRING",
                        "13.6-CREDIT-NOT-PROCESSED")) {
            if (reqBody.contains(code)) {
                return code;
            }
        }
        return "10.4-CARD-ABSENT-FRAUD";
    }

    private static <T> HttpEntity<T> withTenant(TenantId tenantId, T body) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(CorrelationHeaders.TENANT_ID, tenantId.toString());
        return new HttpEntity<>(body, headers);
    }
}
