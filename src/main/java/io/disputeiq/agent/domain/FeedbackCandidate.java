package io.disputeiq.agent.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Scrubbed human-in-the-loop analyst review candidate eligible for promotion to the tenant
 * rulebook.
 */
public record FeedbackCandidate(
        UUID reviewId,
        UUID recommendationId,
        UUID caseId,
        String reasonCode,
        AnalystFeedbackAction action,
        String suggestedRuleCode,
        String suggestedTitle,
        String scrubbedParagraph,
        int charDelta,
        Instant submittedAt) {

    public FeedbackCandidate {
        Objects.requireNonNull(reviewId, "reviewId must not be null");
        Objects.requireNonNull(recommendationId, "recommendationId must not be null");
        Objects.requireNonNull(caseId, "caseId must not be null");
        Objects.requireNonNull(reasonCode, "reasonCode must not be null");
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(suggestedRuleCode, "suggestedRuleCode must not be null");
        Objects.requireNonNull(suggestedTitle, "suggestedTitle must not be null");
        Objects.requireNonNull(scrubbedParagraph, "scrubbedParagraph must not be null");
        Objects.requireNonNull(submittedAt, "submittedAt must not be null");
    }
}
