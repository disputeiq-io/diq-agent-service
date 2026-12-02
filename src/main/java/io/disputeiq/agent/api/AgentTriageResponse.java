package io.disputeiq.agent.api;

import io.disputeiq.agent.domain.CitationRef;
import io.disputeiq.agent.domain.GraphStepTrace;
import io.disputeiq.agent.domain.TriageDecision;
import io.disputeiq.agent.domain.TriageRecommendation;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Triage recommendation response aligned with frontend {@code AgentTriageResult}. */
public record AgentTriageResponse(
        UUID recommendationId,
        UUID tenantId,
        UUID caseId,
        String reasonCode,
        TriageDecision decision,
        double confidenceScore,
        double groundednessScore,
        double citationPrecision,
        String promptVersion,
        List<String> evidenceGaps,
        String representmentDraft,
        List<CitationRef> citations,
        List<GraphStepTrace> stepTraces,
        Instant createdAt,
        RecommendationReviewResponse analystReview) {

    public static AgentTriageResponse fromDomain(TriageRecommendation rec) {
        return new AgentTriageResponse(
                rec.recommendationId(),
                rec.tenantId().value(),
                rec.caseId(),
                rec.reasonCode(),
                rec.decision(),
                rec.confidenceScore(),
                rec.groundednessScore(),
                rec.citationPrecision(),
                rec.promptVersion(),
                rec.evidenceGaps(),
                rec.representmentDraft(),
                rec.citations(),
                rec.stepTraces(),
                rec.createdAt(),
                RecommendationReviewResponse.fromDomain(rec.analystReview()));
    }
}
