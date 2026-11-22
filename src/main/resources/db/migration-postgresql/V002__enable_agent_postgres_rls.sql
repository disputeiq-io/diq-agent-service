ALTER TABLE agent_run_checkpoint ENABLE ROW LEVEL SECURITY;
ALTER TABLE agent_run_checkpoint FORCE ROW LEVEL SECURITY;

CREATE POLICY agent_ckpt_tenant_isolation ON agent_run_checkpoint
    USING (tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE triage_recommendation ENABLE ROW LEVEL SECURITY;
ALTER TABLE triage_recommendation FORCE ROW LEVEL SECURITY;

CREATE POLICY triage_rec_tenant_isolation ON triage_recommendation
    USING (tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true)::uuid);

ALTER TABLE outbox_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE outbox_event FORCE ROW LEVEL SECURITY;

CREATE POLICY agent_outbox_tenant_isolation ON outbox_event
    USING (tenant_id = current_setting('app.tenant_id', true)::uuid)
    WITH CHECK (tenant_id = current_setting('app.tenant_id', true)::uuid);
