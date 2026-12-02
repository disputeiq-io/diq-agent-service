package io.disputeiq.agent.domain;

import io.disputeiq.platform.tenancy.TenantId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Immutable representment draft, citations, guardrail scores, and checkpoint trace. */
public record TriageRecommendation(
        UUID recommendationId,
        TenantId tenantId,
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
        RecommendationReview analystReview) {

    public TriageRecommendation(
            UUID recommendationId,
            TenantId tenantId,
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
            Instant createdAt) {
        this(
                recommendationId,
                tenantId,
                caseId,
                reasonCode,
                decision,
                confidenceScore,
                groundednessScore,
                citationPrecision,
                promptVersion,
                evidenceGaps,
                representmentDraft,
                citations,
                stepTraces,
                createdAt,
                null);
    }

    public TriageRecommendation {
        Objects.requireNonNull(recommendationId, "recommendationId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(caseId, "caseId must not be null");
        Objects.requireNonNull(reasonCode, "reasonCode must not be null");
        Objects.requireNonNull(decision, "decision must not be null");
        Objects.requireNonNull(promptVersion, "promptVersion must not be null");
        Objects.requireNonNull(representmentDraft, "representmentDraft must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        evidenceGaps = evidenceGaps == null ? List.of() : List.copyOf(evidenceGaps);
        citations = citations == null ? List.of() : List.copyOf(citations);
        stepTraces = stepTraces == null ? List.of() : List.copyOf(stepTraces);
    }
}
