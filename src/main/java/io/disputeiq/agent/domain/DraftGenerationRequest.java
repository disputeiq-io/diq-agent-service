package io.disputeiq.agent.domain;

import java.util.List;
import java.util.Objects;

/** Input payload for optional LLM representment draft generation. */
public record DraftGenerationRequest(
        String caseReference,
        String reasonCode,
        String formattedAmount,
        String merchantName,
        TriageDecision decision,
        String cardholderClaim,
        List<String> evidenceSummaries,
        List<String> evidenceGaps,
        List<CitationRef> citations) {

    public DraftGenerationRequest {
        caseReference = caseReference == null ? "" : caseReference;
        reasonCode = Objects.requireNonNull(reasonCode, "reasonCode must not be null");
        formattedAmount = formattedAmount == null ? "" : formattedAmount;
        merchantName = merchantName == null ? "" : merchantName;
        decision = Objects.requireNonNull(decision, "decision must not be null");
        cardholderClaim = cardholderClaim == null ? "" : cardholderClaim;
        evidenceSummaries = evidenceSummaries == null ? List.of() : List.copyOf(evidenceSummaries);
        evidenceGaps = evidenceGaps == null ? List.of() : List.copyOf(evidenceGaps);
        citations = citations == null ? List.of() : List.copyOf(citations);
    }
}
