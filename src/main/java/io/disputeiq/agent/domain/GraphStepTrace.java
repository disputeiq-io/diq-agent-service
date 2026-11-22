package io.disputeiq.agent.domain;

import java.util.Objects;

/** Checkpointed execution trace for one node inside an agentic triage run. */
public record GraphStepTrace(String node, String status, String summary, long durationMs) {

    public GraphStepTrace {
        Objects.requireNonNull(node, "node must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(summary, "summary must not be null");
    }
}
