package io.disputeiq.agent.api;

/** Optional request body for {@code POST /api/v1/agent/evals/run}. */
public record RunEvalsRequest(Boolean includeReviewedCases) {}
