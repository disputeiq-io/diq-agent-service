package io.disputeiq.agent.application;

import io.disputeiq.agent.domain.CitationRef;
import io.disputeiq.agent.domain.EvalCaseResult;
import io.disputeiq.agent.domain.EvalSuiteReport;
import io.disputeiq.agent.domain.GoldenEvalCandidate;
import io.disputeiq.agent.domain.TriageDecision;
import io.disputeiq.agent.domain.TriageRecommendation;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Runs a deterministic synthetic golden dataset against {@link AgentTriageGraphUseCase} and
 * verifies accuracy, retrieval recall@5, citation precision, and groundedness regression gates.
 */
public class TriageEvalHarnessUseCase {

    public static final double MIN_DECISION_ACCURACY = 0.90d;
    public static final double MIN_RETRIEVAL_RECALL = 0.90d;
    public static final double MIN_CITATION_PRECISION = 1.00d;
    public static final double MIN_GROUNDEDNESS = 0.90d;

    private final AgentTriageGraphUseCase triageUseCase;

    public TriageEvalHarnessUseCase(AgentTriageGraphUseCase triageUseCase) {
        this.triageUseCase =
                Objects.requireNonNull(triageUseCase, "triageUseCase must not be null");
    }

    public EvalSuiteReport runGoldenSuite() {
        return runGoldenSuite(false);
    }

    /**
     * Executes the built-in 6-case golden suite, optionally appending sanitized tenant reviewed
     * cases for continuous regression testing.
     */
    public EvalSuiteReport runGoldenSuite(boolean includeReviewedCases) {
        TenantId evalTenant =
                TenantContext.current().orElse(TenantId.of("11111111-1111-1111-1111-111111111111"));
        List<GoldenCase> goldenCases = new ArrayList<>(buildGoldenDataset());
        List<EvalCaseResult> results = new ArrayList<>();

        TenantContext.runWith(
                evalTenant,
                () -> {
                    if (includeReviewedCases) {
                        triageUseCase.exportEvalCandidates().stream()
                                .map(TriageEvalHarnessUseCase::toGoldenCase)
                                .forEach(goldenCases::add);
                    }
                    for (GoldenCase gc : goldenCases) {
                        TriageRecommendation rec = triageUseCase.executeTriage(gc.command());
                        boolean matched = rec.decision() == gc.expectedDecision();
                        boolean retrievedExpectedRule =
                                rec.citations().stream()
                                        .map(CitationRef::ruleCode)
                                        .anyMatch(code -> code.equals(gc.expectedRuleCode()));
                        results.add(
                                new EvalCaseResult(
                                        gc.caseKey(),
                                        gc.expectedDecision(),
                                        rec.decision(),
                                        matched,
                                        retrievedExpectedRule,
                                        rec.citationPrecision(),
                                        rec.groundednessScore()));
                    }
                });

        int total = results.size();
        long decisionHits = results.stream().filter(EvalCaseResult::decisionMatched).count();
        long retrievalHits = results.stream().filter(EvalCaseResult::expectedRuleRetrieved).count();
        double avgCitationPrecision =
                results.stream()
                        .mapToDouble(EvalCaseResult::citationPrecision)
                        .average()
                        .orElse(0.0d);
        double avgGroundedness =
                results.stream()
                        .mapToDouble(EvalCaseResult::groundednessScore)
                        .average()
                        .orElse(0.0d);

        double decisionAccuracy = (double) decisionHits / total;
        double retrievalRecall = (double) retrievalHits / total;
        boolean passedGate =
                decisionAccuracy >= MIN_DECISION_ACCURACY
                        && retrievalRecall >= MIN_RETRIEVAL_RECALL
                        && avgCitationPrecision >= MIN_CITATION_PRECISION
                        && avgGroundedness >= MIN_GROUNDEDNESS;

        return new EvalSuiteReport(
                total,
                decisionAccuracy,
                retrievalRecall,
                avgCitationPrecision,
                avgGroundedness,
                passedGate,
                results);
    }

    private static List<GoldenCase> buildGoldenDataset() {
        return List.of(
                new GoldenCase(
                        "EVAL-10.4-CE30-COMPLETE",
                        TriageDecision.RECOMMEND_REPRESENTMENT,
                        "RULE-VISA-10.4-CE30",
                        new TriageCaseCommand(
                                UUID.randomUUID(),
                                "EVAL-10.4-CE30-COMPLETE",
                                "10.4-CARD-ABSENT-FRAUD",
                                48500L,
                                "USD",
                                "CloudScale Hosting Co",
                                "Cardholder denies online subscription renewal.",
                                2,
                                List.of(
                                        "Two prior undisputed transactions matched device fingerprint dfp_99281a and IP address."))),
                new GoldenCase(
                        "EVAL-10.4-NO-EVIDENCE",
                        TriageDecision.REQUEST_MORE_EVIDENCE,
                        "RULE-VISA-10.4-CE30",
                        new TriageCaseCommand(
                                UUID.randomUUID(),
                                "EVAL-10.4-NO-EVIDENCE",
                                "10.4-CARD-ABSENT-FRAUD",
                                92000L,
                                "USD",
                                "Nebula Compute Cloud",
                                "Unauthorized GPU cluster reservation.",
                                0,
                                List.of())),
                new GoldenCase(
                        "EVAL-13.1-SIGNED-POD",
                        TriageDecision.RECOMMEND_REPRESENTMENT,
                        "RULE-VISA-13.1-POD",
                        new TriageCaseCommand(
                                UUID.randomUUID(),
                                "EVAL-13.1-SIGNED-POD",
                                "13.1-MERCHANDISE-NOT-RECEIVED",
                                129900L,
                                "USD",
                                "Nordic Electronics Retail",
                                "Cardholder reports parcel never arrived.",
                                1,
                                List.of(
                                        "Carrier tracking TRK-UPS-7731 signed delivery to AVS-verified billing address."))),
                new GoldenCase(
                        "EVAL-12.6-DUPLICATE-SETTLEMENT",
                        TriageDecision.ACCEPT_LIABILITY,
                        "RULE-VISA-12.6-DUP",
                        new TriageCaseCommand(
                                UUID.randomUUID(),
                                "EVAL-12.6-DUPLICATE-SETTLEMENT",
                                "12.6-DUPLICATE-PROCESSING",
                                74250L,
                                "USD",
                                "Metro Transit Pass",
                                "Single tap charged twice within two minutes.",
                                1,
                                List.of(
                                        "Duplicate settlement on Terminal T4B same auth 88412A in settlement batch."))),
                new GoldenCase(
                        "EVAL-13.7-CANCELLED-MISSING-PROOF",
                        TriageDecision.REQUEST_MORE_EVIDENCE,
                        "RULE-VISA-13.7-CANCEL",
                        new TriageCaseCommand(
                                UUID.randomUUID(),
                                "EVAL-13.7-CANCELLED-MISSING-PROOF",
                                "13.7-CANCELLED-RECURRING",
                                29900L,
                                "USD",
                                "StreamLine SaaS Analytics",
                                "Cancelled subscription prior to renewal.",
                                0,
                                List.of())),
                new GoldenCase(
                        "EVAL-13.6-CREDIT-ARN-SETTLED",
                        TriageDecision.RECOMMEND_REPRESENTMENT,
                        "RULE-VISA-13.6-CREDIT",
                        new TriageCaseCommand(
                                UUID.randomUUID(),
                                "EVAL-13.6-CREDIT-ARN-SETTLED",
                                "13.6-CREDIT-NOT-PROCESSED",
                                68000L,
                                "USD",
                                "Kinetix Robotics Supply",
                                "Returned actuator kit waiting on credit.",
                                1,
                                List.of(
                                        "Refund credit ARN 7491029384 settled to cardholder account."))));
    }

    private static GoldenCase toGoldenCase(GoldenEvalCandidate candidate) {
        int evidenceCount =
                candidate.expectedDecision() == TriageDecision.REQUEST_MORE_EVIDENCE ? 0 : 1;
        return new GoldenCase(
                candidate.caseKey(),
                candidate.expectedDecision(),
                candidate.expectedRuleCode(),
                new TriageCaseCommand(
                        UUID.randomUUID(),
                        candidate.caseKey(),
                        candidate.reasonCode(),
                        50000L,
                        "USD",
                        "Anonymized Merchant",
                        candidate.scrubbedDraft(),
                        evidenceCount,
                        List.of(candidate.scrubbedDraft())));
    }

    private record GoldenCase(
            String caseKey,
            TriageDecision expectedDecision,
            String expectedRuleCode,
            TriageCaseCommand command) {}
}
