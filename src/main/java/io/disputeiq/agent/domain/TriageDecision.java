package io.disputeiq.agent.domain;

/** Triage outcome proposed by the agent for human-in-the-loop review. */
public enum TriageDecision {
    RECOMMEND_REPRESENTMENT,
    REQUEST_MORE_EVIDENCE,
    ACCEPT_LIABILITY
}
