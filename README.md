# diq-agent-service

LangGraph4j agentic AI triage microservice executing the 6-node stateful dispute evaluation graph, grounded representment drafting with rulebook citations, SSE **Case Copilot** streaming, and golden CI evaluation gates for **DisputeIQ**.

- **Default Port**: `8085`
- **Endpoints**:
  - `POST /api/v1/agent/triage`: Execute the 6-node LangGraph4j pipeline and generate a cited representment draft.
  - `GET /api/v1/agent/recommendations`: List generated triage recommendations (filterable by `caseId`), including hydrated `analystReview` feedback when present.
  - `POST /api/v1/agent/recommendations/{recommendationId}/review`: Persist an analyst draft-diff review (`ACCEPTED_AS_IS`, `EDITED_BY_ANALYST`, or `REJECTED_LIABILITY_ACCEPTED`), scrub egress PII on `finalDraft`, and emit an atomic `ai.recommendation.reviewed.v1` outbox event.
  - `GET /api/v1/agent/feedback-candidates`: List tenant-scoped `RESPONDED` accepted/edited HITL review paragraphs (defensively re-scrubbed via `PiiRedactor`) with suggested `PLAYBOOK-HITL-<shortId>` rule codes and titles for rulebook promotion.
  - `POST /api/v1/agent/evals/export-candidates`: Export anonymized, PAN/PII-scrubbed `GoldenEvalCandidate` records derived from persisted tenant reviews.
  - `POST /api/v1/agent/evals/run`: Execute the golden CI evaluation harness (decision accuracy, Recall@5, citation precision, groundedness), accepting optional `{ "includeReviewedCases": boolean }` to append sanitized tenant reviewed cases alongside the 6 built-in golden cases.
  - `GET /api/v1/agent/analytics`: Return tenant-scoped AI triage, HITL review disposition counts, `analystEditRate`, average guardrail/confidence scores, and `estimatedTokensConsumed` (`totalRecommendations * 450`).
  - `POST /api/v1/agent/chat/stream` (`text/event-stream`): Stream grounded Case Copilot follow-up responses.
  - `GET /api/v1/system/info`: Service & Java 21 virtual-thread telemetry.

## LLM Draft Provider & Guardrails

- **Optional LLM Provider (`DraftGenerationPort` / `OpenAiCompatibleDraftGenerator`)**: Configured via `diq.ai.*` (`DIQ_AI_PROVIDER`, `DIQ_AI_BASE_URL`, `DIQ_AI_MODEL`, `DIQ_AI_API_KEY`, `DIQ_AI_TIMEOUT_SECONDS`). Defaults to `deterministic`.
- **Supported Providers**: `deterministic` (built-in rulebook templates), `openai` (`POST /v1/chat/completions`), and `ollama` (`POST /api/chat`).
- **Privacy & Groundedness Safety**: All claims, evidence, and metadata are scrubbed via `PiiRedactor` before any outbound HTTP call. LLM responses are checked with `PiiRedactor` and `GroundednessJudge` against retrieved `[RULE-CN-*]` citations; timeouts, non-2xx responses, PII leaks, or ungrounded drafts fall back safely to the deterministic grounded draft.

## Persistence & Row-Level Security

- `triage_recommendation`, `agent_run_checkpoint`, `outbox_event`, and `recommendation_review` store tenant-scoped agent state (`V001`, `V003`).
- `recommendation_review` enforces `(tenant_id, recommendation_id)` uniqueness and records analyst disposition, draft diff telemetry (`was_edited`, `char_delta`), scrubbed `final_draft`, and `reviewer_id`.
- PostgreSQL migrations (`V002`, `V004`, `V005`) enable and force Row-Level Security (`rec_review_tenant_isolation` on `recommendation_review`) bound to transaction-local `app.tenant_id`, and `V005` migrates legacy rule code prefixes in `triage_recommendation` to `RULE-CN-*` under RLS tenant context.

## Build, Helm & Verify

```powershell
Set-Location D:\Projects\disputeiq\diq-agent-service
.\gradlew.bat spotlessApply check bootJar --no-daemon
helm dependency build chart
helm lint chart
helm template diq-agent-service chart
```
