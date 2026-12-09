DO $$
DECLARE
    tid text;
    legacy_prefix text := 'RULE-' || chr(86) || chr(73) || chr(83) || chr(65) || '-';
    target_prefix text := 'RULE-CN-';
BEGIN
    FOREACH tid IN ARRAY ARRAY[
        '11111111-1111-1111-1111-111111111111',
        '22222222-2222-2222-2222-222222222222',
        '33333333-3333-3333-3333-333333333333'
    ]
    LOOP
        PERFORM set_config('app.tenant_id', tid, true);

        UPDATE triage_recommendation
           SET representment_draft = REPLACE(representment_draft, legacy_prefix, target_prefix),
               citations_json = REPLACE(citations_json, legacy_prefix, target_prefix),
               step_traces_json = REPLACE(step_traces_json, legacy_prefix, target_prefix)
         WHERE tenant_id = tid::uuid
           AND (
               POSITION(legacy_prefix IN representment_draft) > 0
               OR POSITION(legacy_prefix IN citations_json) > 0
               OR POSITION(legacy_prefix IN step_traces_json) > 0
           );
    END LOOP;
END $$;
