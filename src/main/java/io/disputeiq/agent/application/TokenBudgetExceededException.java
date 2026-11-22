package io.disputeiq.agent.application;

/** Raised when a tenant exceeds its configured LLM token budget. */
public class TokenBudgetExceededException extends RuntimeException {

    public TokenBudgetExceededException(String tenantId) {
        super("Tenant exceeded configured agent token budget: " + tenantId);
    }
}
