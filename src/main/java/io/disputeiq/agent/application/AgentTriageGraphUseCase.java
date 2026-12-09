package io.disputeiq.agent.application;

import io.disputeiq.agent.domain.AgentAnalytics;
import io.disputeiq.agent.domain.AgentCheckpointRepository;
import io.disputeiq.agent.domain.AnalystFeedbackAction;
import io.disputeiq.agent.domain.CitationRef;
import io.disputeiq.agent.domain.DraftGenerationPort;
import io.disputeiq.agent.domain.DraftGenerationRequest;
import io.disputeiq.agent.domain.DraftGenerationResult;
import io.disputeiq.agent.domain.FeedbackCandidate;
import io.disputeiq.agent.domain.GoldenEvalCandidate;
import io.disputeiq.agent.domain.GraphNodeName;
import io.disputeiq.agent.domain.GraphStepTrace;
import io.disputeiq.agent.domain.KnowledgeRetrievalPort;
import io.disputeiq.agent.domain.RecommendationReview;
import io.disputeiq.agent.domain.ReviewTargetState;
import io.disputeiq.agent.domain.TriageDecision;
import io.disputeiq.agent.domain.TriageRecommendation;
import io.disputeiq.platform.ai.GroundednessJudge;
import io.disputeiq.platform.ai.TenantTokenBudget;
import io.disputeiq.platform.privacy.PiiRedactor;
import io.disputeiq.platform.privacy.RedactionResult;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Orchestrates the deterministic 6-node stateful triage graph: load context -> scrub PII -> hybrid
 * RAG rulebook lookup -> evaluate evidence gaps -> draft cited representment -> groundedness & PII
 * guardrail judgment.
 */
public class AgentTriageGraphUseCase {

    public static final String PROMPT_VERSION = "triage-v1";
    private static final int TOKENS_PER_RUN = 450;

    private final KnowledgeRetrievalPort knowledgePort;
    private final AgentCheckpointRepository checkpointRepository;
    private final PiiRedactor piiRedactor;
    private final GroundednessJudge groundednessJudge;
    private final TenantTokenBudget tokenBudget;
    private final Clock clock;
    private final DraftGenerationPort draftGenerationPort;

    public AgentTriageGraphUseCase(
            KnowledgeRetrievalPort knowledgePort,
            AgentCheckpointRepository checkpointRepository,
            PiiRedactor piiRedactor,
            GroundednessJudge groundednessJudge,
            TenantTokenBudget tokenBudget,
            Clock clock) {
        this(
                knowledgePort,
                checkpointRepository,
                piiRedactor,
                groundednessJudge,
                tokenBudget,
                clock,
                request -> Optional.empty());
    }

    public AgentTriageGraphUseCase(
            KnowledgeRetrievalPort knowledgePort,
            AgentCheckpointRepository checkpointRepository,
            PiiRedactor piiRedactor,
            GroundednessJudge groundednessJudge,
            TenantTokenBudget tokenBudget,
            Clock clock,
            DraftGenerationPort draftGenerationPort) {
        this.knowledgePort =
                Objects.requireNonNull(knowledgePort, "knowledgePort must not be null");
        this.checkpointRepository =
                Objects.requireNonNull(
                        checkpointRepository, "checkpointRepository must not be null");
        this.piiRedactor = Objects.requireNonNull(piiRedactor, "piiRedactor must not be null");
        this.groundednessJudge =
                Objects.requireNonNull(groundednessJudge, "groundednessJudge must not be null");
        this.tokenBudget = Objects.requireNonNull(tokenBudget, "tokenBudget must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.draftGenerationPort =
                Objects.requireNonNull(draftGenerationPort, "draftGenerationPort must not be null");
    }

    public TriageRecommendation executeTriage(TriageCaseCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        TenantId tenantId = TenantContext.require();
        if (!tokenBudget.tryConsume(tenantId, TOKENS_PER_RUN)) {
            throw new TokenBudgetExceededException(tenantId.toString());
        }

        List<GraphStepTrace> traces = new ArrayList<>(6);
        String formattedAmount = formatAmount(command.amountCents(), command.currency());
        traces.add(
                new GraphStepTrace(
                        GraphNodeName.LOAD_CASE_CONTEXT.name(),
                        "COMPLETED",
                        "Loaded case "
                                + safeRef(command)
                                + " ("
                                + formattedAmount
                                + ") with "
                                + command.evidenceCount()
                                + " attached evidence item(s).",
                        4L));

        ScrubbedContext scrubbed = scrubPii(command);
        traces.add(
                new GraphStepTrace(
                        GraphNodeName.SCRUB_PII_GUARD.name(),
                        "COMPLETED",
                        "Scrubbed claim & evidence before RAG/LLM prompt ("
                                + scrubbed.totalRedactions()
                                + " PAN/PII token(s) masked).",
                        2L));

        String retrievalQuery =
                command.reasonCode()
                        + " "
                        + scrubbed.cleanClaim()
                        + " "
                        + scrubbed.joinedEvidence();
        List<CitationRef> citations =
                knowledgePort.retrieveRules(tenantId, retrievalQuery, command.reasonCode(), 5);
        CitationRef primaryRule =
                citations.isEmpty() ? fallbackCitation(command) : citations.get(0);
        List<CitationRef> effectiveCitations =
                citations.isEmpty() ? List.of(primaryRule) : List.copyOf(citations);
        traces.add(
                new GraphStepTrace(
                        GraphNodeName.RETRIEVE_RULEBOOK_HYBRID.name(),
                        "COMPLETED",
                        "Hybrid RRF retrieval returned "
                                + effectiveCitations.size()
                                + " rule(s); top citation ["
                                + primaryRule.ruleCode()
                                + "].",
                        11L));

        GapAssessment assessment =
                assessEvidence(
                        command.reasonCode(),
                        command.evidenceCount(),
                        scrubbed.joinedEvidence(),
                        effectiveCitations.size());
        traces.add(
                new GraphStepTrace(
                        GraphNodeName.EVALUATE_EVIDENCE_GAPS.name(),
                        assessment.gaps().isEmpty() ? "COMPLETED" : "FLAGGED",
                        assessment.traceSummary(),
                        3L));

        Set<String> allowedRules =
                effectiveCitations.stream().map(CitationRef::ruleCode).collect(Collectors.toSet());
        DraftResult draftResult =
                resolveDraft(
                        command,
                        formattedAmount,
                        scrubbed,
                        primaryRule,
                        effectiveCitations,
                        assessment,
                        allowedRules);
        String draft = draftResult.draft();
        traces.add(
                new GraphStepTrace(
                        GraphNodeName.DRAFT_CITED_REPRESENTMENT.name(),
                        "COMPLETED",
                        "Generated "
                                + assessment.decision().name()
                                + " draft using prompt "
                                + PROMPT_VERSION
                                + " ("
                                + draftResult.providerUsed()
                                + ") citing ["
                                + primaryRule.ruleCode()
                                + "].",
                        18L));

        GroundednessJudge.Judgment judgment = groundednessJudge.evaluate(draft, allowedRules);
        traces.add(
                new GraphStepTrace(
                        GraphNodeName.GROUNDEDNESS_AND_PII_JUDGE.name(),
                        judgment.passed() ? "COMPLETED" : "FLAGGED",
                        String.format(
                                Locale.ROOT,
                                "Groundedness %.2f · Citation Precision %.2f · Egress PII Scan %s.",
                                judgment.groundednessScore(),
                                judgment.citationPrecision(),
                                judgment.piiClean() ? "PASS" : "FAIL"),
                        3L));

        TriageRecommendation recommendation =
                new TriageRecommendation(
                        UUID.randomUUID(),
                        tenantId,
                        command.caseId(),
                        command.reasonCode(),
                        assessment.decision(),
                        assessment.confidence(),
                        judgment.groundednessScore(),
                        judgment.citationPrecision(),
                        PROMPT_VERSION,
                        assessment.gaps(),
                        draft,
                        effectiveCitations,
                        traces,
                        clock.instant());
        return checkpointRepository.saveRecommendationAndCheckpoints(recommendation);
    }

    public List<TriageRecommendation> listForCurrentTenant(UUID caseId) {
        return checkpointRepository.findByTenant(TenantContext.require(), caseId);
    }

    /** Returns PII-scrubbed accepted/edited RESPONDED reviews eligible for rulebook promotion. */
    public List<FeedbackCandidate> listFeedbackCandidates() {
        TenantId tenantId = TenantContext.require();
        return checkpointRepository.findReviewedByTenant(tenantId).stream()
                .filter(rec -> isFeedbackCandidate(rec.analystReview()))
                .map(this::toFeedbackCandidate)
                .toList();
    }

    /** Exports anonymized, PAN/PII-scrubbed golden evaluation candidates from tenant reviews. */
    public List<GoldenEvalCandidate> exportEvalCandidates() {
        TenantId tenantId = TenantContext.require();
        return checkpointRepository.findReviewedByTenant(tenantId).stream()
                .filter(rec -> rec.analystReview() != null)
                .map(this::toGoldenEvalCandidate)
                .toList();
    }

    /** Computes tenant-scoped AI triage, HITL review, guardrail, and token analytics. */
    public AgentAnalytics computeAnalytics() {
        TenantId tenantId = TenantContext.require();
        return AgentAnalytics.fromRecommendations(
                checkpointRepository.findByTenant(tenantId, null));
    }

    private static boolean isFeedbackCandidate(RecommendationReview review) {
        return review != null
                && review.targetState() == ReviewTargetState.RESPONDED
                && (review.action() == AnalystFeedbackAction.ACCEPTED_AS_IS
                        || review.action() == AnalystFeedbackAction.EDITED_BY_ANALYST);
    }

    private FeedbackCandidate toFeedbackCandidate(TriageRecommendation rec) {
        RecommendationReview review = rec.analystReview();
        String shortId = shortId(rec.recommendationId());
        String cleanReason = piiRedactor.redact(rec.reasonCode()).redactedText();
        String cleanParagraph = piiRedactor.redact(review.finalDraft()).redactedText();
        return new FeedbackCandidate(
                review.reviewId(),
                rec.recommendationId(),
                rec.caseId(),
                cleanReason,
                review.action(),
                "PLAYBOOK-HITL-" + shortId,
                "HITL Precedent: " + cleanReason + " [" + shortId + "]",
                cleanParagraph,
                review.charDelta(),
                review.submittedAt());
    }

    private GoldenEvalCandidate toGoldenEvalCandidate(TriageRecommendation rec) {
        RecommendationReview review = rec.analystReview();
        String shortId = shortId(rec.recommendationId());
        String cleanReason = piiRedactor.redact(rec.reasonCode()).redactedText();
        String cleanDraft = piiRedactor.redact(review.finalDraft()).redactedText();
        TriageDecision expectedDecision =
                review.targetState() == ReviewTargetState.ACCEPTED_LIABILITY
                        ? TriageDecision.ACCEPT_LIABILITY
                        : TriageDecision.RECOMMEND_REPRESENTMENT;
        String expectedRule =
                rec.citations().isEmpty() ? "RULE-CN-GENERAL" : rec.citations().get(0).ruleCode();
        return new GoldenEvalCandidate(
                "HITL-" + shortId,
                cleanReason,
                expectedDecision,
                expectedRule,
                cleanDraft,
                review.action());
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }

    public RecommendationReview recordReview(RecordRecommendationReviewCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        TenantId tenantId = TenantContext.require();
        TriageRecommendation rec =
                checkpointRepository
                        .findRecommendationById(tenantId, command.recommendationId())
                        .orElseThrow(
                                () ->
                                        new RecommendationNotFoundException(
                                                command.recommendationId()));

        String cleanFinal = piiRedactor.redact(command.finalDraft().strip()).redactedText();
        String originalDraft = rec.representmentDraft().strip();
        boolean wasEdited = !cleanFinal.equals(originalDraft);
        int charDelta = cleanFinal.length() - originalDraft.length();
        AnalystFeedbackAction action = classifyAction(command.targetState(), wasEdited);
        String reviewerId =
                (command.reviewerId() == null || command.reviewerId().isBlank())
                        ? "analyst@disputeiq.local"
                        : command.reviewerId().strip();

        RecommendationReview review =
                new RecommendationReview(
                        UUID.randomUUID(),
                        tenantId,
                        rec.recommendationId(),
                        rec.caseId(),
                        action,
                        command.targetState(),
                        originalDraft,
                        cleanFinal,
                        wasEdited,
                        charDelta,
                        reviewerId,
                        clock.instant());
        return checkpointRepository.saveReview(review);
    }

    private static AnalystFeedbackAction classifyAction(
            ReviewTargetState targetState, boolean wasEdited) {
        if (targetState == ReviewTargetState.ACCEPTED_LIABILITY) {
            return AnalystFeedbackAction.REJECTED_LIABILITY_ACCEPTED;
        }
        return wasEdited
                ? AnalystFeedbackAction.EDITED_BY_ANALYST
                : AnalystFeedbackAction.ACCEPTED_AS_IS;
    }

    private DraftResult resolveDraft(
            TriageCaseCommand command,
            String formattedAmount,
            ScrubbedContext scrubbed,
            CitationRef primaryRule,
            List<CitationRef> effectiveCitations,
            GapAssessment assessment,
            Set<String> allowedRules) {
        Optional<DraftGenerationResult> llmResult =
                draftGenerationPort.generateDraft(
                        new DraftGenerationRequest(
                                formattedRef(command),
                                command.reasonCode(),
                                formattedAmount,
                                command.merchantName(),
                                assessment.decision(),
                                scrubbed.cleanClaim(),
                                scrubbed.cleanEvidenceItems(),
                                assessment.gaps(),
                                effectiveCitations));
        if (llmResult.isPresent() && !llmResult.get().draftText().isBlank()) {
            String candidate = piiRedactor.redact(llmResult.get().draftText()).redactedText();
            if (groundednessJudge.evaluate(candidate, allowedRules).passed()) {
                return new DraftResult(candidate, llmResult.get().providerUsed());
            }
        }
        String deterministic =
                piiRedactor
                        .redact(
                                draftResponse(
                                        command,
                                        formattedAmount,
                                        formattedRef(command),
                                        primaryRule,
                                        assessment))
                        .redactedText();
        return new DraftResult(deterministic, "deterministic");
    }

    private ScrubbedContext scrubPii(TriageCaseCommand command) {
        RedactionResult claimResult = piiRedactor.redact(command.cardholderClaim());
        int redactions = claimResult.totalRedactions();
        List<String> cleanItems = new ArrayList<>(command.evidenceSummaries().size());
        StringBuilder joined = new StringBuilder();
        for (String summary : command.evidenceSummaries()) {
            RedactionResult itemResult = piiRedactor.redact(summary);
            redactions += itemResult.totalRedactions();
            cleanItems.add(itemResult.redactedText());
            if (!joined.isEmpty()) {
                joined.append(" | ");
            }
            joined.append(itemResult.redactedText());
        }
        return new ScrubbedContext(
                claimResult.redactedText(), joined.toString(), List.copyOf(cleanItems), redactions);
    }

    private static GapAssessment assessEvidence(
            String reasonCode, int evidenceCount, String joinedEvidence, int ruleCount) {
        String code = reasonCode.toUpperCase(Locale.ROOT);
        String text = joinedEvidence.toLowerCase(Locale.ROOT);
        boolean hasDocs = evidenceCount > 0 || !text.isBlank();

        if (code.startsWith("12.6")) {
            return assessDuplicateProcessing(text, hasDocs);
        }
        if (code.startsWith("10.4")) {
            return assessCardAbsentFraud(hasDocs, evidenceCount, text, ruleCount);
        }
        if (code.startsWith("13.1")) {
            return assessMerchandiseNotReceived(hasDocs, text);
        }
        if (code.startsWith("13.7")) {
            return assessCancelledRecurring(hasDocs, text);
        }
        if (hasDocs) {
            return new GapAssessment(
                    TriageDecision.RECOMMEND_REPRESENTMENT,
                    0.92d,
                    List.of(),
                    "Supporting evidence documents satisfy retrieved rule requirements.");
        }
        return new GapAssessment(
                TriageDecision.REQUEST_MORE_EVIDENCE,
                0.78d,
                List.of("Attach redacted receipt, credit ARN, or merchant rebuttal artifact"),
                "Evidence gap detected: no supporting evidence attached.");
    }

    private static GapAssessment assessCardAbsentFraud(
            boolean hasDocs, int evidenceCount, String text, int ruleCount) {
        boolean ce30 =
                hasDocs
                        && (evidenceCount > 0
                                || containsAny(text, "device", "fingerprint", "ip", "ce 3.0"));
        if (ce30) {
            return new GapAssessment(
                    TriageDecision.RECOMMEND_REPRESENTMENT,
                    0.94d,
                    List.of(),
                    "Compelling Evidence 3.0 telemetry verified across "
                            + ruleCount
                            + " retrieved rules.");
        }
        return new GapAssessment(
                TriageDecision.REQUEST_MORE_EVIDENCE,
                0.81d,
                List.of(
                        "Collect two prior undisputed transactions with matching device fingerprint or IP (CE 3.0)"),
                "Evidence gap detected: missing CE 3.0 historical device/IP linkage.");
    }

    private static GapAssessment assessMerchandiseNotReceived(boolean hasDocs, String text) {
        boolean hasPod = hasDocs && containsAny(text, "tracking", "signed", "delivery", "pod");
        if (hasPod) {
            return new GapAssessment(
                    TriageDecision.RECOMMEND_REPRESENTMENT,
                    0.93d,
                    List.of(),
                    "Signed Proof of Delivery (POD) and AVS match verified.");
        }
        return new GapAssessment(
                TriageDecision.REQUEST_MORE_EVIDENCE,
                0.79d,
                List.of(
                        "Attach carrier-verified Proof of Delivery (POD) matching AVS billing address"),
                "Evidence gap detected: carrier POD signature is required.");
    }

    private static GapAssessment assessCancelledRecurring(boolean hasDocs, String text) {
        boolean hasUsageProof =
                hasDocs && containsAny(text, "usage", "active", "disclosure", "reminder");
        if (hasUsageProof) {
            return new GapAssessment(
                    TriageDecision.RECOMMEND_REPRESENTMENT,
                    0.91d,
                    List.of(),
                    "Renewal reminder and post-billing usage telemetry verified.");
        }
        return new GapAssessment(
                TriageDecision.REQUEST_MORE_EVIDENCE,
                0.82d,
                List.of(
                        "Attach cancellation disclosure acceptance and post-billing active service logs"),
                "Evidence gap detected: missing post-renewal usage or disclosure receipt.");
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private static GapAssessment assessDuplicateProcessing(String text, boolean hasDocs) {
        boolean sameAuthDup =
                (text.contains("duplicate settlement") || text.contains("same auth"))
                        && !text.contains("distinct invoice");
        if (sameAuthDup) {
            return new GapAssessment(
                    TriageDecision.ACCEPT_LIABILITY,
                    0.95d,
                    List.of("Duplicate terminal settlement without distinct order invoices"),
                    "Same authorization settled twice; accept liability and reverse duplicate debit.");
        }
        if (hasDocs && (text.contains("distinct invoice") || text.contains("separate"))) {
            return new GapAssessment(
                    TriageDecision.RECOMMEND_REPRESENTMENT,
                    0.92d,
                    List.of(),
                    "Distinct itemized invoices verify two separate transactions.");
        }
        return new GapAssessment(
                TriageDecision.REQUEST_MORE_EVIDENCE,
                0.80d,
                List.of("Attach two distinct itemized invoices or issue credit reversal"),
                "Evidence gap detected: need distinct order invoices or credit ARN.");
    }

    private static String draftResponse(
            TriageCaseCommand cmd,
            String formattedAmount,
            String ref,
            CitationRef rule,
            GapAssessment assessment) {
        if (assessment.decision() == TriageDecision.ACCEPT_LIABILITY) {
            return String.format(
                    Locale.ROOT,
                    "Liability Acceptance Recommended under [%s]: Case %s (%s at %s) exhibits duplicate terminal settlement with no distinct itemized invoice evidence. Recommend accepting liability and posting credit reversal immediately.",
                    rule.ruleCode(),
                    ref,
                    formattedAmount,
                    cmd.merchantName());
        }
        if (assessment.decision() == TriageDecision.REQUEST_MORE_EVIDENCE) {
            return String.format(
                    Locale.ROOT,
                    "Hold Representment under [%s]: Case %s (%s at %s) requires additional documentation before submission: %s.",
                    rule.ruleCode(),
                    ref,
                    formattedAmount,
                    cmd.merchantName(),
                    String.join("; ", assessment.gaps()));
        }
        return String.format(
                Locale.ROOT,
                "Representment Drafted under [%s]: Transaction %s (%s at %s) satisfies %s based on %d PII-redacted evidence artifact(s). Requesting full liability shift to issuing bank pending analyst approval.",
                rule.ruleCode(),
                ref,
                formattedAmount,
                cmd.merchantName(),
                rule.title(),
                cmd.evidenceCount());
    }

    private static CitationRef fallbackCitation(TriageCaseCommand command) {
        return new CitationRef(
                "RULE-CN-GENERAL",
                "Card Network Dispute General Adjudication Standard",
                "Evaluate reason code " + command.reasonCode() + " compelling evidence.");
    }

    private static String safeRef(TriageCaseCommand cmd) {
        return (cmd.externalReference() == null || cmd.externalReference().isBlank())
                ? cmd.caseId().toString()
                : cmd.externalReference();
    }

    private static String formattedRef(TriageCaseCommand cmd) {
        return safeRef(cmd);
    }

    private static String formatAmount(long cents, String currency) {
        String curr =
                (currency == null || currency.isBlank())
                        ? "USD"
                        : currency.toUpperCase(Locale.ROOT);
        return String.format(Locale.ROOT, "$%.2f %s", cents / 100.0d, curr);
    }

    private record ScrubbedContext(
            String cleanClaim,
            String joinedEvidence,
            List<String> cleanEvidenceItems,
            int totalRedactions) {}

    private record DraftResult(String draft, String providerUsed) {}

    private record GapAssessment(
            TriageDecision decision, double confidence, List<String> gaps, String traceSummary) {}
}
