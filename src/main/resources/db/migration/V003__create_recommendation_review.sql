CREATE TABLE IF NOT EXISTS recommendation_review (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    recommendation_id UUID NOT NULL,
    case_id UUID NOT NULL,
    action VARCHAR(64) NOT NULL,
    target_state VARCHAR(64) NOT NULL,
    original_draft TEXT NOT NULL,
    final_draft TEXT NOT NULL,
    was_edited BOOLEAN NOT NULL,
    char_delta INT NOT NULL,
    reviewer_id VARCHAR(128) NOT NULL,
    submitted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_rec_review_tenant_recommendation UNIQUE (tenant_id, recommendation_id)
);

CREATE INDEX IF NOT EXISTS idx_rec_review_tenant_case
    ON recommendation_review (tenant_id, case_id, submitted_at DESC);
