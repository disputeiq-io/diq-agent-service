package io.disputeiq.agent.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/** Request payload triggering a stateful LangGraph4j triage workflow for a dispute case. */
public record TriageCaseRequest(
        @NotNull UUID caseId,
        String externalReference,
        @NotBlank String reasonCode,
        long amountCents,
        String currency,
        @NotBlank String merchantName,
        String cardholderClaim,
        int evidenceCount,
        List<String> evidenceSummaries) {}
