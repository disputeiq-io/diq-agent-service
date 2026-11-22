CREATE TABLE IF NOT EXISTS agent_run_checkpoint (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    recommendation_id UUID NOT NULL,
    case_id UUID NOT NULL,
    step_order INT NOT NULL,
    node_name VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    summary TEXT NOT NULL,
    duration_ms BIGINT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_agent_ckpt_tenant_case
    ON agent_run_checkpoint (tenant_id, case_id, step_order ASC);

CREATE TABLE IF NOT EXISTS triage_recommendation (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    case_id UUID NOT NULL,
    reason_code VARCHAR(64) NOT NULL,
    decision VARCHAR(64) NOT NULL,
    confidence_score DOUBLE PRECISION NOT NULL,
    groundedness_score DOUBLE PRECISION NOT NULL,
    citation_precision DOUBLE PRECISION NOT NULL,
    prompt_version VARCHAR(32) NOT NULL,
    evidence_gaps_json TEXT NOT NULL,
    representment_draft TEXT NOT NULL,
    citations_json TEXT NOT NULL,
    step_traces_json TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_triage_rec_tenant_case
    ON triage_recommendation (tenant_id, case_id, created_at DESC);

CREATE TABLE IF NOT EXISTS outbox_event (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id VARCHAR(64) NOT NULL,
    event_type VARCHAR(128) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    payload_json TEXT NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE
);
