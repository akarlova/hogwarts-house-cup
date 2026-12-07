ALTER TABLE activities ADD COLUMN tie_breaker BOOLEAN NOT NULL DEFAULT FALSE;

CREATE UNIQUE INDEX activities_unfinished_tie_breaker_uk
    ON activities (competition_id)
    WHERE tie_breaker AND status <> 'COMPLETED';

ALTER TABLE score_events
    ADD COLUMN activity_id BIGINT,
    ADD CONSTRAINT score_events_activity_competition_fk
        FOREIGN KEY (activity_id, competition_id) REFERENCES activities (id, competition_id);
