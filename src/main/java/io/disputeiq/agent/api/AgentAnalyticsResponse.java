package io.disputeiq.agent.api;

import io.disputeiq.agent.domain.AgentAnalytics;

/** Tenant-scoped AI triage, HITL review, guardrail, and estimated token usage summary. */
public record AgentAnalyticsResponse(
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

    public static AgentAnalyticsResponse fromDomain(AgentAnalytics analytics) {
        return new AgentAnalyticsResponse(
                analytics.totalRecommendations(),
                analytics.totalReviews(),
                analytics.acceptedAsIsCount(),
                analytics.editedByAnalystCount(),
                analytics.rejectedLiabilityCount(),
                analytics.analystEditRate(),
                analytics.averageGroundedness(),
                analytics.averageCitationPrecision(),
                analytics.averageConfidence(),
                analytics.estimatedTokensConsumed());
    }
}
