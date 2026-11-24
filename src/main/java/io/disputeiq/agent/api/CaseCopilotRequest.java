package io.disputeiq.agent.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/** Request payload for SSE-streaming conversational dispute case copilot turns. */
public record CaseCopilotRequest(
        @NotNull UUID caseId,
        String externalReference,
        @NotBlank String reasonCode,
        long amountCents,
        String currency,
        String merchantName,
        String cardholderClaim,
        @NotBlank String question,
        List<String> evidenceSummaries,
        List<String> conversationHistory) {}
