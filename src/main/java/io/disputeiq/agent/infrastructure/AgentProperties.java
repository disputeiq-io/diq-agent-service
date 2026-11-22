package io.disputeiq.agent.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Typed configuration for knowledge-service hybrid retrieval URL and per-tenant token limits. */
@ConfigurationProperties(prefix = "diq.agent")
public record AgentProperties(String knowledgeServiceUrl, int dailyTokenBudget) {

    public AgentProperties {
        if (knowledgeServiceUrl == null || knowledgeServiceUrl.isBlank()) {
            knowledgeServiceUrl = "http://localhost:8084";
        }
        if (dailyTokenBudget <= 0) {
            dailyTokenBudget = 250000;
        }
    }
}
