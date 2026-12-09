package io.disputeiq.agent.domain;

import java.util.Objects;

/** Generated representment draft and the provider identifier that produced it. */
public record DraftGenerationResult(String draftText, String providerUsed) {

    public DraftGenerationResult {
        Objects.requireNonNull(draftText, "draftText must not be null");
        Objects.requireNonNull(providerUsed, "providerUsed must not be null");
    }
}
