package io.disputeiq.agent.api;

import io.disputeiq.agent.domain.AnalystFeedbackAction;
import io.disputeiq.agent.domain.FeedbackCandidate;
import java.time.Instant;
import java.util.UUID;

/** API representation of a scrubbed HITL feedback candidate for rulebook promotion. */
public record FeedbackCandidateResponse(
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

    public static FeedbackCandidateResponse fromDomain(FeedbackCandidate candidate) {
        return new FeedbackCandidateResponse(
                candidate.reviewId(),
                candidate.recommendationId(),
                candidate.caseId(),
                candidate.reasonCode(),
                candidate.action(),
                candidate.suggestedRuleCode(),
                candidate.suggestedTitle(),
                candidate.scrubbedParagraph(),
                candidate.charDelta(),
                candidate.submittedAt());
    }
}
