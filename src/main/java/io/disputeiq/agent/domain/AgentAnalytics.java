package io.disputeiq.agent.domain;

import java.util.List;

/** Pure-Java tenant AI triage, HITL review, guardrail, and token-consumption analytics summary. */
public record AgentAnalytics(
        long totalRecommendations,
        long totalReviews,
        long acceptedAsIsCount,
        long editedByAnalystCount,
        long rejectedLiabilityCount,
        double analystEditRate,
        double averageGroundedness,
        double averageCitationPrecision,
        double averageConfidence,
        long estimatedTokensConsumed) {

    private static final long ESTIMATED_TOKENS_PER_RECOMMENDATION = 450L;

    /** Computes tenant-scoped analytics from persisted triage recommendations and reviews. */
    public static AgentAnalytics fromRecommendations(List<TriageRecommendation> recommendations) {
        if (recommendations == null || recommendations.isEmpty()) {
            return new AgentAnalytics(0L, 0L, 0L, 0L, 0L, 0.0d, 0.0d, 0.0d, 0.0d, 0L);
        }
        long totalRecs = recommendations.size();
        long accepted = 0L;
        long edited = 0L;
        long rejected = 0L;
        double sumGroundedness = 0.0d;
        double sumCitationPrecision = 0.0d;
        double sumConfidence = 0.0d;

        for (TriageRecommendation rec : recommendations) {
            sumGroundedness += rec.groundednessScore();
            sumCitationPrecision += rec.citationPrecision();
            sumConfidence += rec.confidenceScore();
            RecommendationReview review = rec.analystReview();
            if (review != null) {
                switch (review.action()) {
                    case ACCEPTED_AS_IS -> accepted++;
                    case EDITED_BY_ANALYST -> edited++;
                    case REJECTED_LIABILITY_ACCEPTED -> rejected++;
                    default -> {
                        // Ignore unknown future enum constants gracefully.
                    }
                }
            }
        }

        long totalReviews = accepted + edited + rejected;
        double editRate = totalReviews == 0L ? 0.0d : (double) edited / totalReviews;
        return new AgentAnalytics(
                totalRecs,
                totalReviews,
                accepted,
                edited,
                rejected,
                editRate,
                sumGroundedness / totalRecs,
                sumCitationPrecision / totalRecs,
                sumConfidence / totalRecs,
                totalRecs * ESTIMATED_TOKENS_PER_RECOMMENDATION);
    }
}
