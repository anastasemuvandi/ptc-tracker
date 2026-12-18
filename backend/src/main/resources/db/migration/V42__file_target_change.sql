-- Changes of a file's target date after registration, each with its reason.
-- A change is never edited or deleted.
CREATE TABLE file_target_change (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    institution_id  uuid        NOT NULL REFERENCES institution (id) ON DELETE RESTRICT,
    file_id         uuid        NOT NULL REFERENCES proc_file (id) ON DELETE RESTRICT,
    from_date       date,
    to_date         date        NOT NULL,
    reason          text        NOT NULL CHECK (length(trim(reason)) > 0),
    changed_by      uuid        NOT NULL REFERENCES app_user (id) ON DELETE RESTRICT,
    changed_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_target_change_institution ON file_target_change (institution_id);
CREATE INDEX ix_target_change_file ON file_target_change (file_id, changed_at);
CREATE INDEX ix_target_change_by ON file_target_change (changed_by);

ALTER TABLE file_target_change ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON file_target_change TO ptc_app
    USING (institution_id = app_current_institution())
    WITH CHECK (institution_id = app_current_institution());
GRANT SELECT, INSERT ON file_target_change TO ptc_app;
