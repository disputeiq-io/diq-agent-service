package io.disputeiq.agent.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Command triggering the 6-node stateful LangGraph4j-style triage workflow for a dispute case. */
public record TriageCaseCommand(
        UUID caseId,
        String externalReference,
        String reasonCode,
        long amountCents,
        String currency,
        String merchantName,
        String cardholderClaim,
        int evidenceCount,
        List<String> evidenceSummaries) {

    public TriageCaseCommand {
        Objects.requireNonNull(caseId, "caseId must not be null");
        Objects.requireNonNull(reasonCode, "reasonCode must not be null");
        Objects.requireNonNull(merchantName, "merchantName must not be null");
        evidenceSummaries = evidenceSummaries == null ? List.of() : List.copyOf(evidenceSummaries);
    }
}
