package io.disputeiq.agent.application;

import io.disputeiq.agent.domain.ReviewTargetState;
import java.util.Objects;
import java.util.UUID;

/** Command to record an analyst review and scrubbed final draft for a triage recommendation. */
public record RecordRecommendationReviewCommand(
        UUID recommendationId,
        ReviewTargetState targetState,
        String finalDraft,
        String reviewerId) {

    public RecordRecommendationReviewCommand {
        Objects.requireNonNull(recommendationId, "recommendationId must not be null");
        Objects.requireNonNull(targetState, "targetState must not be null");
        Objects.requireNonNull(finalDraft, "finalDraft must not be null");
    }
}
