package io.disputeiq.agent.domain;

import java.util.Optional;

/** Port for optional external LLM representment draft generation with deterministic fallback. */
public interface DraftGenerationPort {

    Optional<DraftGenerationResult> generateDraft(DraftGenerationRequest request);
}
