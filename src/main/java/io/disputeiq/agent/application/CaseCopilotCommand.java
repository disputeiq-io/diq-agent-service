package io.disputeiq.agent.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Command carrying redacted case context, evidence summaries, and analyst follow-up question. */
public record CaseCopilotCommand(
        UUID caseId,
        String externalReference,
        String reasonCode,
        long amountCents,
        String currency,
        String merchantName,
        String cardholderClaim,
        String question,
        List<String> evidenceSummaries,
        List<String> conversationHistory) {

    public CaseCopilotCommand {
        Objects.requireNonNull(caseId, "caseId must not be null");
        if (reasonCode == null || reasonCode.isBlank()) {
            throw new IllegalArgumentException("reasonCode must not be blank");
        }
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("question must not be blank");
        }
        evidenceSummaries = evidenceSummaries == null ? List.of() : List.copyOf(evidenceSummaries);
        conversationHistory =
                conversationHistory == null ? List.of() : List.copyOf(conversationHistory);
    }
}
