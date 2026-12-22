ALTER TABLE competition_result_revisions
    ADD COLUMN ceremony_language VARCHAR(2) NOT NULL DEFAULT 'EN',
    ADD CONSTRAINT competition_result_revisions_ceremony_language_ck
        CHECK (ceremony_language IN ('EN', 'RU'));
