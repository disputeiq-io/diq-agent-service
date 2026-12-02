ALTER TABLE recommendation_review ENABLE ROW LEVEL SECURITY;
ALTER TABLE recommendation_review FORCE ROW LEVEL SECURITY;

CREATE POLICY rec_review_tenant_isolation ON recommendation_review
    USING (tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true)::uuid);
