package io.disputeiq.agent.api;

import io.disputeiq.agent.domain.ReviewTargetState;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request payload submitting an analyst review and final draft for a triage recommendation. */
public record RecordReviewRequest(
        @NotNull ReviewTargetState targetState,
        @NotBlank String finalDraft,
        @Size(max = 128) String reviewerId) {}
