package io.disputeiq.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.disputeiq.agent.application.AgentTriageGraphUseCase;
import io.disputeiq.agent.application.TokenBudgetExceededException;
import io.disputeiq.agent.application.TriageCaseCommand;
import io.disputeiq.agent.application.TriageEvalHarnessUseCase;
import io.disputeiq.agent.domain.AgentCheckpointRepository;
import io.disputeiq.agent.domain.EvalSuiteReport;
import io.disputeiq.agent.domain.RecommendationReview;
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
                        .toList();
            }

            @Override
            public Optional<TriageRecommendation> findRecommendationById(
                    TenantId tenantId, UUID recommendationId) {
                return stored.stream()
                        .filter(r -> r.tenantId().equals(tenantId))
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
