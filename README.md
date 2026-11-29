# diq-agent-service

LangGraph4j agentic AI triage microservice executing the 6-node stateful dispute evaluation graph, grounded representment drafting with rulebook citations, SSE **Case Copilot** streaming, and golden CI evaluation gates for **DisputeIQ**.

- **Default Port**: `8085`
- **Endpoints**:
  - `POST /api/v1/agent/triage`: Execute the 6-node LangGraph4j pipeline and generate a cited representment draft.
  - `GET /api/v1/agent/recommendations`: List generated triage recommendations (filterable by `caseId`).
  - `POST /api/v1/agent/chat/stream` (`text/event-stream`): Stream grounded Case Copilot follow-up responses.
  - `POST /api/v1/agent/evals/run`: Execute the golden CI evaluation harness (decision accuracy, Recall@5, citation precision, groundedness).
  - `GET /api/v1/system/info`: Service & Java 21 virtual-thread telemetry.

## Build & Verify

```powershell
Set-Location D:\Projects\disputeiq\diq-agent-service
.\gradlew.bat check --no-daemon
```
