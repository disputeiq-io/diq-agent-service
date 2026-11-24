package io.disputeiq.agent.domain;

import io.disputeiq.platform.tenancy.TenantId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Grounded, PII-scrubbed conversational copilot reply scoped to a single dispute case. */
public record CaseCopilotReply(
        UUID replyId,
        TenantId tenantId,
        UUID caseId,
        String answer,
        List<CitationRef> citations,
        double groundednessScore,
        int redactedTokensCount,
        Instant createdAt) {

    public CaseCopilotReply {
        Objects.requireNonNull(replyId, "replyId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(caseId, "caseId must not be null");
        Objects.requireNonNull(answer, "answer must not be null");
        citations = citations == null ? List.of() : List.copyOf(citations);
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }
}
