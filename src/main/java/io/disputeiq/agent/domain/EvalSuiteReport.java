package io.disputeiq.agent.domain;

import java.util.List;
import java.util.Objects;

/** Aggregate evaluation report enforced as a regression gate in CI and test builds. */
public record EvalSuiteReport(
        int totalCases,
        double decisionAccuracy,
        double retrievalRecallAt5,
        double citationPrecision,
        double averageGroundedness,
        boolean passedGate,
        List<EvalCaseResult> caseResults) {

    public EvalSuiteReport {
        caseResults = caseResults == null ? List.of() : List.copyOf(caseResults);
        Objects.requireNonNull(caseResults, "caseResults must not be null");
    }
}
