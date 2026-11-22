package io.disputeiq.agent.domain;

import java.util.Objects;

/** Verified policy or rulebook citation linked to a triage recommendation. */
public record CitationRef(String ruleCode, String title, String snippet) {

    public CitationRef {
        Objects.requireNonNull(ruleCode, "ruleCode must not be null");
        Objects.requireNonNull(title, "title must not be null");
        Objects.requireNonNull(snippet, "snippet must not be null");
    }
}
