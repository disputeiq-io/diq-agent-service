package io.disputeiq.agent.domain;

import io.disputeiq.platform.tenancy.TenantId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence port for durable triage graph checkpoints, recommendations, and outbox events. */
public interface AgentCheckpointRepository {

    TriageRecommendation saveRecommendationAndCheckpoints(TriageRecommendation recommendation);

    List<TriageRecommendation> findByTenant(TenantId tenantId, UUID caseId);

    List<TriageRecommendation> findReviewedByTenant(TenantId tenantId);

    Optional<TriageRecommendation> findRecommendationById(TenantId tenantId, UUID recommendationId);

    RecommendationReview saveReview(RecommendationReview review);
}
