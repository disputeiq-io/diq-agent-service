package io.disputeiq.agent.application;

import io.disputeiq.agent.domain.CaseCopilotReply;
import io.disputeiq.agent.domain.CitationRef;
import io.disputeiq.agent.domain.KnowledgeRetrievalPort;
import io.disputeiq.platform.ai.GroundednessJudge;
import io.disputeiq.platform.ai.TenantTokenBudget;
import io.disputeiq.platform.privacy.PiiRedactor;
import io.disputeiq.platform.privacy.RedactionResult;
import io.disputeiq.platform.tenancy.TenantContext;
import io.disputeiq.platform.tenancy.TenantId;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Answers analyst follow-up questions grounded in tenant-scoped hybrid RAG citations and scrubbed
 * case evidence while enforcing token budgets and egress PII checks.
 */
public class CaseCopilotUseCase {

    private static final int TOKENS_PER_TURN = 180;

    private final KnowledgeRetrievalPort knowledgePort;
    private final PiiRedactor piiRedactor;
    private final GroundednessJudge groundednessJudge;
    private final TenantTokenBudget tokenBudget;
    private final Clock clock;

    public CaseCopilotUseCase(
            KnowledgeRetrievalPort knowledgePort,
            PiiRedactor piiRedactor,
            GroundednessJudge groundednessJudge,
            TenantTokenBudget tokenBudget,
            Clock clock) {
        this.knowledgePort =
                Objects.requireNonNull(knowledgePort, "knowledgePort must not be null");
        this.piiRedactor = Objects.requireNonNull(piiRedactor, "piiRedactor must not be null");
        this.groundednessJudge =
                Objects.requireNonNull(groundednessJudge, "groundednessJudge must not be null");
        this.tokenBudget = Objects.requireNonNull(tokenBudget, "tokenBudget must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public CaseCopilotReply answer(CaseCopilotCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        TenantId tenantId = TenantContext.require();
        if (!tokenBudget.tryConsume(tenantId, TOKENS_PER_TURN)) {
            throw new TokenBudgetExceededException(tenantId.toString());
        }

        ScrubbedCopilotContext scrubbed = scrubInputs(command);
        String retrievalQuery =
                command.reasonCode()
                        + " "
                        + scrubbed.cleanQuestion()
                        + " "
                        + scrubbed.joinedEvidence();
        List<CitationRef> citations =
                knowledgePort.retrieveRules(tenantId, retrievalQuery, command.reasonCode(), 4);
        List<CitationRef> effectiveCitations =
                citations.isEmpty() ? List.of(fallbackCitation(command)) : List.copyOf(citations);

        String rawAnswer = buildCitedAnswer(command, scrubbed, effectiveCitations);
        RedactionResult egressCheck = piiRedactor.redact(rawAnswer);
        String cleanAnswer = egressCheck.redactedText();
        int totalRedactions = scrubbed.redactions() + egressCheck.totalRedactions();

        Set<String> allowedRules =
                effectiveCitations.stream().map(CitationRef::ruleCode).collect(Collectors.toSet());
        GroundednessJudge.Judgment judgment = groundednessJudge.evaluate(cleanAnswer, allowedRules);

        return new CaseCopilotReply(
                UUID.randomUUID(),
                tenantId,
                command.caseId(),
                cleanAnswer,
                effectiveCitations,
                judgment.groundednessScore(),
                totalRedactions,
                clock.instant());
    }

    private ScrubbedCopilotContext scrubInputs(CaseCopilotCommand command) {
        RedactionResult questionResult = piiRedactor.redact(command.question());
        RedactionResult claimResult =
                piiRedactor.redact(
                        command.cardholderClaim() == null ? "" : command.cardholderClaim());
        int totalRedactions = questionResult.totalRedactions() + claimResult.totalRedactions();

        StringBuilder evidenceBuilder = new StringBuilder();
        for (String item : command.evidenceSummaries()) {
            RedactionResult redacted = piiRedactor.redact(item);
            totalRedactions += redacted.totalRedactions();
            if (!evidenceBuilder.isEmpty()) {
                evidenceBuilder.append(" | ");
            }
            evidenceBuilder.append(redacted.redactedText());
        }
        for (String turn : command.conversationHistory()) {
            RedactionResult redactedTurn = piiRedactor.redact(turn);
            totalRedactions += redactedTurn.totalRedactions();
        }
        return new ScrubbedCopilotContext(
                questionResult.redactedText(),
                claimResult.redactedText(),
                evidenceBuilder.toString(),
                totalRedactions);
    }

    private static String buildCitedAnswer(
            CaseCopilotCommand command,
            ScrubbedCopilotContext scrubbed,
            List<CitationRef> citations) {
        CitationRef primary = citations.get(0);
        String ref = safeRef(command);
        String amount = formatAmount(command.amountCents(), command.currency());
        String merchant = safeMerchant(command);
        String qLower = scrubbed.cleanQuestion().toLowerCase(Locale.ROOT);
        int evidenceCount = command.evidenceSummaries().size();

        if (containsAny(qLower, "missing", "gap", "checklist", "need", "document")) {
            return buildChecklistAnswer(
                    ref, merchant, amount, command.reasonCode(), evidenceCount, primary);
        }
        if (containsAny(qLower, "bullet", "rebuttal", "summary", "draft", "write")) {
            return buildBulletAnswer(ref, merchant, amount, evidenceCount, citations);
        }
        if (containsAny(qLower, "liability", "accept", "fight", "represent", "strategy")) {
            return buildStrategyAnswer(
                    ref, merchant, amount, command.reasonCode(), evidenceCount, primary);
        }
        if (containsAny(qLower, "rule", "policy", "cite", "citation", "playbook")) {
            return buildPolicyAnswer(ref, command.reasonCode(), citations);
        }
        return buildGeneralAnswer(
                ref,
                merchant,
                amount,
                command.reasonCode(),
                evidenceCount,
                scrubbed.cleanClaim(),
                primary);
    }

    private static String buildChecklistAnswer(
            String ref,
            String merchant,
            String amount,
            String reasonCode,
            int evidenceCount,
            CitationRef primary) {
        return String.format(
                Locale.ROOT,
                "Evidence checklist for %s (%s, %s at %s) under [%s]: Currently %d redacted artifact(s) attached. To satisfy %s, verify itemized order confirmation, customer identity/device linkage or signed carrier POD, and complete PII scrubbing before submitting representment.",
                ref,
                reasonCode,
                amount,
                merchant,
                primary.ruleCode(),
                evidenceCount,
                primary.title());
    }

    private static String buildBulletAnswer(
            String ref,
            String merchant,
            String amount,
            int evidenceCount,
            List<CitationRef> citations) {
        CitationRef primary = citations.get(0);
        String secondaryTag =
                citations.size() > 1 ? " and [" + citations.get(1).ruleCode() + "]" : "";
        return String.format(
                Locale.ROOT,
                "Representment talking points for %s (%s at %s) citing [%s]%s: (1) Transaction is verified by %d PII-redacted evidence record(s). (2) Supporting telemetry satisfies %s (%s). (3) Requesting full chargeback reversal upon analyst sign-off.",
                ref,
                amount,
                merchant,
                primary.ruleCode(),
                secondaryTag,
                evidenceCount,
                primary.title(),
                primary.snippet());
    }

    private static String buildStrategyAnswer(
            String ref,
            String merchant,
            String amount,
            String reasonCode,
            int evidenceCount,
            CitationRef primary) {
        String recommendation =
                evidenceCount == 0
                        ? "Hold in EVIDENCE_COLLECTION until compelling proof is uploaded, or accept liability if no offsetting documentation exists."
                        : reasonCode.startsWith("12.6")
                                ? "If settlement records confirm duplicate terminal capture without distinct invoices, accept liability promptly; otherwise attach distinct itemized invoices."
                                : "Proceed with representment once the case reaches AWAITING_REVIEW and analyst approves the redacted draft.";
        return String.format(
                Locale.ROOT,
                "Strategy for %s (%s at %s, %s) grounded in [%s]: %s Policy guidance: %s",
                ref,
                amount,
                merchant,
                reasonCode,
                primary.ruleCode(),
                recommendation,
                primary.snippet());
    }

    private static String buildPolicyAnswer(
            String ref, String reasonCode, List<CitationRef> citations) {
        String joined =
                citations.stream()
                        .map(c -> "[" + c.ruleCode() + "] " + c.title() + ": " + c.snippet())
                        .collect(Collectors.joining(" | "));
        return String.format(
                Locale.ROOT, "Top retrieved rules for %s (%s): %s", ref, reasonCode, joined);
    }

    private static String buildGeneralAnswer(
            String ref,
            String merchant,
            String amount,
            String reasonCode,
            int evidenceCount,
            String cleanClaim,
            CitationRef primary) {
        return String.format(
                Locale.ROOT,
                "Case %s (%s at %s · %s) has %d attached evidence document(s). Cardholder claim summary: \"%s\". Primary authority [%s] (%s): %s",
                ref,
                amount,
                merchant,
                reasonCode,
                evidenceCount,
                cleanClaim,
                primary.ruleCode(),
                primary.title(),
                primary.snippet());
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private static CitationRef fallbackCitation(CaseCopilotCommand command) {
        return new CitationRef(
                "RULE-VISA-GENERAL",
                "Card Network Dispute Adjudication Guideline",
                "Verify compelling evidence requirements for reason code " + command.reasonCode());
    }

    private static String safeRef(CaseCopilotCommand cmd) {
        return (cmd.externalReference() == null || cmd.externalReference().isBlank())
                ? cmd.caseId().toString()
                : cmd.externalReference();
    }

    private static String safeMerchant(CaseCopilotCommand cmd) {
        return (cmd.merchantName() == null || cmd.merchantName().isBlank())
                ? "Merchant"
                : cmd.merchantName();
    }

    private static String formatAmount(long cents, String currency) {
        String curr =
                (currency == null || currency.isBlank())
                        ? "USD"
                        : currency.toUpperCase(Locale.ROOT);
        return String.format(Locale.ROOT, "$%.2f %s", cents / 100.0d, curr);
    }

    private record ScrubbedCopilotContext(
            String cleanQuestion, String cleanClaim, String joinedEvidence, int redactions) {}
}
