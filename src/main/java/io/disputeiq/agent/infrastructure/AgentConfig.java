package io.disputeiq.agent.infrastructure;

import io.disputeiq.agent.application.AgentTriageGraphUseCase;
import io.disputeiq.agent.application.CaseCopilotUseCase;
import io.disputeiq.agent.application.TriageEvalHarnessUseCase;
import io.disputeiq.agent.domain.AgentCheckpointRepository;
import io.disputeiq.agent.domain.DraftGenerationPort;
import io.disputeiq.agent.domain.KnowledgeRetrievalPort;
import io.disputeiq.platform.ai.GroundednessJudge;
import io.disputeiq.platform.ai.TenantTokenBudget;
import io.disputeiq.platform.privacy.PiiRedactor;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Infrastructure wiring for the 6-node triage graph, guardrails, token budgets, and CI evals. */
@Configuration
@EnableConfigurationProperties({AgentProperties.class, LlmProviderProperties.class})
public class AgentConfig {

    @Bean
    public PiiRedactor piiRedactor() {
        return new PiiRedactor();
    }

    @Bean
    public GroundednessJudge groundednessJudge(PiiRedactor piiRedactor) {
        return new GroundednessJudge(piiRedactor);
    }

    @Bean
    public TenantTokenBudget tenantTokenBudget(AgentProperties properties) {
        return new TenantTokenBudget(properties.dailyTokenBudget());
    }

    @Bean
    public AgentTriageGraphUseCase agentTriageGraphUseCase(
            KnowledgeRetrievalPort knowledgePort,
            AgentCheckpointRepository checkpointRepository,
            PiiRedactor piiRedactor,
            GroundednessJudge groundednessJudge,
            TenantTokenBudget tokenBudget,
            Clock clock,
            DraftGenerationPort draftGenerationPort) {
        return new AgentTriageGraphUseCase(
                knowledgePort,
                checkpointRepository,
                piiRedactor,
                groundednessJudge,
                tokenBudget,
                clock,
                draftGenerationPort);
    }

    @Bean
    public TriageEvalHarnessUseCase triageEvalHarnessUseCase(
            AgentTriageGraphUseCase triageUseCase) {
        return new TriageEvalHarnessUseCase(triageUseCase);
    }

    @Bean
    public CaseCopilotUseCase caseCopilotUseCase(
            KnowledgeRetrievalPort knowledgePort,
            PiiRedactor piiRedactor,
            GroundednessJudge groundednessJudge,
            TenantTokenBudget tokenBudget,
            Clock clock) {
        return new CaseCopilotUseCase(
                knowledgePort, piiRedactor, groundednessJudge, tokenBudget, clock);
    }
}
