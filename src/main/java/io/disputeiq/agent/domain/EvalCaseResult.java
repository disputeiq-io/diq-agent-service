package io.disputeiq.agent.domain;

import java.util.Objects;

/** Single case evaluation outcome inside the golden CI evaluation suite. */
public record EvalCaseResult(
        String caseKey,
        TriageDecision expectedDecision,
        TriageDecision actualDecision,
        boolean decisionMatched,
        boolean expectedRuleRetrieved,
        double citationPrecision,
        double groundednessScore) {

    public EvalCaseResult {
        Objects.requireNonNull(caseKey, "caseKey must not be null");
        Objects.requireNonNull(expectedDecision, "expectedDecision must not be null");
        Objects.requireNonNull(actualDecision, "actualDecision must not be null");
    }
}
