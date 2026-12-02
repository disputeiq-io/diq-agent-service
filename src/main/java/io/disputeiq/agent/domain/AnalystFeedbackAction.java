package io.disputeiq.agent.domain;

/** Classification of the analyst's disposition against an AI-generated triage recommendation. */
public enum AnalystFeedbackAction {
    ACCEPTED_AS_IS,
    EDITED_BY_ANALYST,
    REJECTED_LIABILITY_ACCEPTED
}
