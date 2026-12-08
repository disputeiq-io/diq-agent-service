package io.disputeiq.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.disputeiq.agent.application.AgentTriageGraphUseCase;
import io.disputeiq.agent.application.RecordRecommendationReviewCommand;
import io.disputeiq.agent.application.TokenBudgetExceededException;
import io.disputeiq.agent.application.TriageCaseCommand;
import io.disputeiq.agent.application.TriageEvalHarnessUseCase;
import io.disputeiq.agent.domain.AgentAnalytics;
import io.disputeiq.agent.domain.AgentCheckpointRepository;
import io.disputeiq.agent.domain.AnalystFeedbackAction;
import io.disputeiq.agent.domain.EvalSuiteReport;
import io.disputeiq.agent.domain.FeedbackCandidate;
import io.disputeiq.agent.domain.GoldenEvalCandidate;
import io.disputeiq.agent.domain.RecommendationReview;
import io.disputeiq.agent.domain.ReviewTargetState;
import io.disputeiq.agent.domain.TriageDecision;
import io.disputeiq.agent.domain.TriageRecommendation;
import io.disputeiq.agent.infrastructure.RestClientKnowledgeRetrievalAdapter;
import io.disputeiq.platform.ai.GroundednessJudge;
import io.disputeiq.platform.ai.TenantTokenBudget;
import io.disputeiq.platform.privacy.PiiRedactor;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

class AgentEvalGateTest {

    @Test
    void passesGoldenEvalRegressionGateAcrossAllReasonCodes() {
        PiiRedactor redactor = new PiiRedactor();
        AgentTriageGraphUseCase triageUseCase =
                new AgentTriageGraphUseCase(
                        (tenantId, query, reasonCode, topK) ->
                                RestClientKnowledgeRetrievalAdapter.fallbackForReasonCode(
                                        reasonCode),
                        inMemoryRepo(),
                        redactor,
                        new GroundednessJudge(redactor),
                        new TenantTokenBudget(100_000),
                        Clock.fixed(Instant.parse("2026-11-22T10:00:00Z"), ZoneOffset.UTC));
        TriageEvalHarnessUseCase evalHarness = new TriageEvalHarnessUseCase(triageUseCase);

        EvalSuiteReport report = evalHarness.runGoldenSuite();

        assertThat(report.totalCases()).isEqualTo(6);
        assertThat(report.passedGate()).isTrue();
        assertThat(report.decisionAccuracy())
                .isGreaterThanOrEqualTo(TriageEvalHarnessUseCase.MIN_DECISION_ACCURACY);
        assertThat(report.retrievalRecallAt5())
                .isGreaterThanOrEqualTo(TriageEvalHarnessUseCase.MIN_RETRIEVAL_RECALL);
        assertThat(report.citationPrecision())
                .isEqualTo(TriageEvalHarnessUseCase.MIN_CITATION_PRECISION);
        assertThat(report.averageGroundedness())
                .isGreaterThanOrEqualTo(TriageEvalHarnessUseCase.MIN_GROUNDEDNESS);
    }

    @Test
    void enforcesTenantTokenBudgetAndCoversFallbackDecisions() {
        PiiRedactor redactor = new PiiRedactor();
        AgentTriageGraphUseCase triageUseCase =
                new AgentTriageGraphUseCase(
                        (tenantId, query, reasonCode, topK) ->
                                RestClientKnowledgeRetrievalAdapter.fallbackForReasonCode(
                                        reasonCode),
                        inMemoryRepo(),
                        redactor,
                        new GroundednessJudge(redactor),
                        new TenantTokenBudget(500),
                        Clock.systemUTC());

        TenantId tenant = TenantId.random();
        TenantContext.runWith(
                tenant,
                () -> {
                    TriageRecommendation rec =
                            triageUseCase.executeTriage(
                                    new TriageCaseCommand(
                                            UUID.randomUUID(),
                                            "CASE-126-INV",
                                            "12.6-DUPLICATE-PROCESSING",
                                            25000L,
                                            "USD",
                                            "Merchant A",
                                            "Claim",
                                            2,
                                            List.of("Two distinct invoice numbers attached.")));
                    assertThat(rec.decision()).isEqualTo(TriageDecision.RECOMMEND_REPRESENTMENT);

                    assertThatThrownBy(
                                    () ->
                                            triageUseCase.executeTriage(
                                                    new TriageCaseCommand(
                                                            UUID.randomUUID(),
                                                            "",
                                                            "99.9-UNKNOWN",
                                                            1000L,
                                                            null,
                                                            "Merchant B",
                                                            null,
                                                            0,
                                                            List.of())))
                            .isInstanceOf(TokenBudgetExceededException.class);
                });
    }

    @Test
    void buildsHitlFeedbackCandidatesEvalExportsAnalyticsAndAppendsReviewedEvalCases() {
        PiiRedactor redactor = new PiiRedactor();
        AgentCheckpointRepository repo = inMemoryRepo();
        AgentTriageGraphUseCase triageUseCase =
                new AgentTriageGraphUseCase(
                        (tenantId, query, reasonCode, topK) ->
                                RestClientKnowledgeRetrievalAdapter.fallbackForReasonCode(
                                        reasonCode),
                        repo,
                        redactor,
                        new GroundednessJudge(redactor),
                        new TenantTokenBudget(100_000),
                        Clock.fixed(Instant.parse("2026-11-22T10:00:00Z"), ZoneOffset.UTC));
        TriageEvalHarnessUseCase evalHarness = new TriageEvalHarnessUseCase(triageUseCase);

        TenantId tenant = TenantId.random();
        TenantContext.runWith(
                tenant,
                () -> {
                    AgentAnalytics emptyAnalytics = triageUseCase.computeAnalytics();
                    assertThat(emptyAnalytics.totalRecommendations()).isZero();
                    assertThat(emptyAnalytics.totalReviews()).isZero();
                    assertThat(emptyAnalytics.analystEditRate()).isZero();
                    assertThat(emptyAnalytics.averageGroundedness()).isZero();
                    assertThat(emptyAnalytics.averageCitationPrecision()).isZero();
                    assertThat(emptyAnalytics.averageConfidence()).isZero();
                    assertThat(emptyAnalytics.estimatedTokensConsumed()).isZero();

                    TriageRecommendation rec1 =
                            triageUseCase.executeTriage(
                                    new TriageCaseCommand(
                                            UUID.randomUUID(),
                                            "CASE-HITL-1",
                                            "10.4-CARD-ABSENT-FRAUD",
                                            48500L,
                                            "USD",
                                            "CloudScale",
                                            "Unauthorized renewal",
                                            2,
                                            List.of("CE 3.0 device fingerprint dfp_111 matched.")));
                    TriageRecommendation rec2 =
                            triageUseCase.executeTriage(
                                    new TriageCaseCommand(
                                            UUID.randomUUID(),
                                            "CASE-HITL-2",
                                            "13.1-MERCHANDISE-NOT-RECEIVED",
                                            22000L,
                                            "USD",
                                            "Nordic Retail",
                                            "Parcel missing",
                                            1,
                                            List.of("Signed carrier tracking POD confirmed.")));
                    TriageRecommendation rec3 =
                            triageUseCase.executeTriage(
                                    new TriageCaseCommand(
                                            UUID.randomUUID(),
                                            "CASE-HITL-3",
                                            "12.6-DUPLICATE-PROCESSING",
                                            15000L,
                                            "USD",
                                            "Transit Pass",
                                            "Charged twice",
                                            1,
                                            List.of("Duplicate settlement on same auth.")));

                    triageUseCase.recordReview(
                            new RecordRecommendationReviewCommand(
                                    rec1.recommendationId(),
                                    ReviewTargetState.RESPONDED,
                                    "Verified CE 3.0 device dfp_111 for card 4111-1111-1111-1111 and user@alpha.example",
                                    "analyst1@alpha.example"));
                    triageUseCase.recordReview(
                            new RecordRecommendationReviewCommand(
                                    rec2.recommendationId(),
                                    ReviewTargetState.RESPONDED,
                                    rec2.representmentDraft(),
                                    "analyst2@alpha.example"));
                    triageUseCase.recordReview(
                            new RecordRecommendationReviewCommand(
                                    rec3.recommendationId(),
                                    ReviewTargetState.ACCEPTED_LIABILITY,
                                    "Accepting liability for duplicate capture.",
                                    "lead@alpha.example"));

                    List<FeedbackCandidate> candidates = triageUseCase.listFeedbackCandidates();
                    assertThat(candidates).hasSize(2);
                    assertThat(candidates)
                            .extracting(FeedbackCandidate::recommendationId)
                            .containsExactlyInAnyOrder(
                                    rec1.recommendationId(), rec2.recommendationId());
                    FeedbackCandidate editedCandidate =
                            candidates.stream()
                                    .filter(
                                            c ->
                                                    c.recommendationId()
                                                            .equals(rec1.recommendationId()))
                                    .findFirst()
                                    .orElseThrow();
                    assertThat(editedCandidate.action())
                            .isEqualTo(AnalystFeedbackAction.EDITED_BY_ANALYST);
                    assertThat(editedCandidate.suggestedRuleCode()).startsWith("PLAYBOOK-HITL-");
                    assertThat(editedCandidate.suggestedTitle()).isNotBlank();
                    assertThat(editedCandidate.scrubbedParagraph())
                            .doesNotContain("4111-1111-1111-1111")
                            .doesNotContain("user@alpha.example")
                            .contains("****-****-****-1111")
                            .contains("[REDACTED_EMAIL]");

                    List<GoldenEvalCandidate> exported = triageUseCase.exportEvalCandidates();
                    assertThat(exported).hasSize(3);
                    assertThat(exported)
                            .allSatisfy(
                                    ec -> {
                                        assertThat(ec.caseKey()).startsWith("HITL-");
                                        assertThat(ec.scrubbedDraft())
                                                .doesNotContain("4111-1111-1111-1111")
                                                .doesNotContain("user@alpha.example");
                                    });
                    assertThat(exported)
                            .extracting(GoldenEvalCandidate::expectedDecision)
                            .containsExactlyInAnyOrder(
                                    TriageDecision.RECOMMEND_REPRESENTMENT,
                                    TriageDecision.RECOMMEND_REPRESENTMENT,
                                    TriageDecision.ACCEPT_LIABILITY);

                    AgentAnalytics analytics = triageUseCase.computeAnalytics();
                    assertThat(analytics.totalRecommendations()).isEqualTo(3L);
                    assertThat(analytics.totalReviews()).isEqualTo(3L);
                    assertThat(analytics.acceptedAsIsCount()).isEqualTo(1L);
                    assertThat(analytics.editedByAnalystCount()).isEqualTo(1L);
                    assertThat(analytics.rejectedLiabilityCount()).isEqualTo(1L);
                    assertThat(analytics.analystEditRate()).isEqualTo(1.0d / 3.0d);
                    assertThat(analytics.estimatedTokensConsumed()).isEqualTo(3L * 450L);
                    assertThat(analytics.averageGroundedness()).isGreaterThan(0.0d);
                    assertThat(analytics.averageCitationPrecision()).isEqualTo(1.0d);
                    assertThat(analytics.averageConfidence()).isGreaterThan(0.9d);

                    EvalSuiteReport augmentedReport = evalHarness.runGoldenSuite(true);
                    assertThat(augmentedReport.totalCases()).isEqualTo(9);
                    assertThat(augmentedReport.caseResults())
                            .filteredOn(r -> r.caseKey().startsWith("HITL-"))
                            .hasSize(3);
                });
    }

    private static AgentCheckpointRepository inMemoryRepo() {
        CopyOnWriteArrayList<TriageRecommendation> stored = new CopyOnWriteArrayList<>();
        CopyOnWriteArrayList<RecommendationReview> reviews = new CopyOnWriteArrayList<>();
        return new AgentCheckpointRepository() {
            @Override
            public TriageRecommendation saveRecommendationAndCheckpoints(
                    TriageRecommendation recommendation) {
                stored.add(recommendation);
                return recommendation;
            }

            @Override
            public List<TriageRecommendation> findByTenant(TenantId tenantId, UUID caseId) {
                return stored.stream()
                        .filter(r -> r.tenantId().equals(tenantId))
                        .filter(r -> caseId == null || r.caseId().equals(caseId))
                        .map(
                                r -> {
                                    RecommendationReview rev =
                                            reviews.stream()
                                                    .filter(
                                                            rv ->
                                                                    rv.tenantId().equals(tenantId)
                                                                            && rv.recommendationId()
                                                                                    .equals(
                                                                                            r
                                                                                                    .recommendationId()))
                                                    .findFirst()
                                                    .orElse(null);
                                    return new TriageRecommendation(
                                            r.recommendationId(),
                                            r.tenantId(),
                                            r.caseId(),
                                            r.reasonCode(),
                                            r.decision(),
                                            r.confidenceScore(),
                                            r.groundednessScore(),
                                            r.citationPrecision(),
                                            r.promptVersion(),
                                            r.evidenceGaps(),
                                            r.representmentDraft(),
                                            r.citations(),
                                            r.stepTraces(),
                                            r.createdAt(),
                                            rev);
                                })
                        .toList();
            }

            @Override
            public List<TriageRecommendation> findReviewedByTenant(TenantId tenantId) {
                return findByTenant(tenantId, null).stream()
                        .filter(r -> r.analystReview() != null)
                        .toList();
            }

            @Override
            public Optional<TriageRecommendation> findRecommendationById(
                    TenantId tenantId, UUID recommendationId) {
                return findByTenant(tenantId, null).stream()
                        .filter(r -> r.recommendationId().equals(recommendationId))
                        .findFirst();
            }

            @Override
            public RecommendationReview saveReview(RecommendationReview review) {
                reviews.removeIf(
                        existing ->
                                existing.tenantId().equals(review.tenantId())
                                        && existing.recommendationId()
                                                .equals(review.recommendationId()));
                reviews.add(review);
                return review;
            }
        };
    }
}
