package io.disputeiq.agent.api;

import java.util.List;

/** Collection envelope wrapping tenant-scoped agent recommendations. */
public record RecommendationListResponse(List<AgentTriageResponse> items) {}
