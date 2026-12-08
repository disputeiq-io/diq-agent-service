package io.disputeiq.agent.api;

import java.util.List;

/** Collection envelope wrapping tenant-scoped HITL feedback candidates. */
public record FeedbackCandidateListResponse(List<FeedbackCandidateResponse> items) {}
