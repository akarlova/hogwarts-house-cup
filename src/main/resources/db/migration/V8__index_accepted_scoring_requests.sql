CREATE UNIQUE INDEX point_operation_audit_accepted_request_uk
    ON point_operation_audit (competition_id, actor_id, request_id)
    WHERE action = 'STANDALONE_SCORE_ACCEPTED' AND request_id IS NOT NULL;
