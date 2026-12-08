package io.disputeiq.agent.api;

import io.disputeiq.agent.domain.GoldenEvalCandidate;
import java.util.List;

/** Collection envelope wrapping anonymized, PAN/PII-scrubbed golden evaluation candidates. */
public record EvalCandidateExportResponse(List<GoldenEvalCandidate> items) {}
