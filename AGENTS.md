# diq-agent-service

- **Role**: LangGraph4j triage & drafting graphs, tools, Case Copilot, and CI evals
- **Port**: 8085
- **Backing Store**: PostgreSQL (agent_db)
- **Publishes**: ai.case.triaged.v1, ai.recommendation.generated.v1
- **Consumes**: dispute.case.filed.v1, document.evidence.extracted.v1
- **Verification**: `.\mvnw.cmd verify`

Follow `.agents/skills/disputeiq-engineering/SKILL.md`.