package io.disputeiq.agent.domain;

/** Deterministic node identifiers for the 6-stage stateful triage orchestration graph. */
public enum GraphNodeName {
    LOAD_CASE_CONTEXT,
    SCRUB_PII_GUARD,
    RETRIEVE_RULEBOOK_HYBRID,
    EVALUATE_EVIDENCE_GAPS,
    DRAFT_CITED_REPRESENTMENT,
    GROUNDEDNESS_AND_PII_JUDGE
}
