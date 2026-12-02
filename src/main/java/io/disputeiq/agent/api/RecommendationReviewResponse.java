package io.disputeiq.agent.api;

import io.disputeiq.agent.domain.AnalystFeedbackAction;
import io.disputeiq.agent.domain.RecommendationReview;
import io.disputeiq.agent.domain.ReviewTargetState;
import java.time.Instant;
import java.util.UUID;

/** Persisted analyst review and draft-diff telemetry exposed in agent API responses. */
public record RecommendationReviewResponse(
        UUID reviewId,
        UUID tenantId,
        UUID recommendationId,
        UUID caseId,
        AnalystFeedbackAction action,
        ReviewTargetState targetState,
        String originalDraft,
        String finalDraft,
        boolean wasEdited,
        int charDelta,
        String reviewerId,
        Instant submittedAt) {

    public static RecommendationReviewResponse fromDomain(RecommendationReview review) {
        if (review == null) {
            return null;
        }
        return new RecommendationReviewResponse(
                review.reviewId(),
                review.tenantId().value(),
                review.recommendationId(),
                review.caseId(),
                review.action(),
                review.targetState(),
                review.originalDraft(),
                review.finalDraft(),
                review.wasEdited(),
                review.charDelta(),
                review.reviewerId(),
                review.submittedAt());
    }
}
