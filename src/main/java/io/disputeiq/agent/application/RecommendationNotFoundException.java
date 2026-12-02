package io.disputeiq.agent.application;

import java.util.UUID;

/** Raised when a triage recommendation does not exist within the active tenant scope. */
public class RecommendationNotFoundException extends RuntimeException {

    public RecommendationNotFoundException(UUID recommendationId) {
        super("Triage recommendation not found: " + recommendationId);
    }
}
