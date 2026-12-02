package io.disputeiq.agent.domain;

import io.disputeiq.platform.tenancy.TenantId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable analyst review and scrubbed draft diff linked to a triage recommendation. */
public record RecommendationReview(
        UUID reviewId,
        TenantId tenantId,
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

    public RecommendationReview {
        Objects.requireNonNull(reviewId, "reviewId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(recommendationId, "recommendationId must not be null");
        Objects.requireNonNull(caseId, "caseId must not be null");
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(targetState, "targetState must not be null");
        Objects.requireNonNull(originalDraft, "originalDraft must not be null");
        Objects.requireNonNull(finalDraft, "finalDraft must not be null");
        Objects.requireNonNull(reviewerId, "reviewerId must not be null");
        Objects.requireNonNull(submittedAt, "submittedAt must not be null");
    }
}
