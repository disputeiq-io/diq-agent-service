package io.disputeiq.agent.api;

import io.disputeiq.agent.domain.ReviewTargetState;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** Request payload submitting an analyst review and final draft for a triage recommendation. */
public record RecordReviewRequest(
        @NotNull ReviewTargetState targetState, @NotBlank String finalDraft, String reviewerId) {}
