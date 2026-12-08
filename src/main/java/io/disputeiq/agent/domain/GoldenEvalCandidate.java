package io.disputeiq.agent.domain;

import java.util.Objects;

/**
 * Anonymized, PAN/PII-scrubbed golden evaluation candidate derived from a persisted analyst review.
 */
public record GoldenEvalCandidate(
        String caseKey,
        String reasonCode,
        TriageDecision expectedDecision,
        String expectedRuleCode,
        String scrubbedDraft,
        AnalystFeedbackAction reviewerAction) {

    public GoldenEvalCandidate {
        Objects.requireNonNull(caseKey, "caseKey must not be null");
        Objects.requireNonNull(reasonCode, "reasonCode must not be null");
        Objects.requireNonNull(expectedDecision, "expectedDecision must not be null");
        Objects.requireNonNull(expectedRuleCode, "expectedRuleCode must not be null");
        Objects.requireNonNull(scrubbedDraft, "scrubbedDraft must not be null");
        Objects.requireNonNull(reviewerAction, "reviewerAction must not be null");
    }
}
