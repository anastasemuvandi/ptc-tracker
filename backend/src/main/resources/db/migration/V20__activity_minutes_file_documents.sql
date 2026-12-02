-- Minutes per agenda activity: officers record the deliberation and outcome
-- of each activity; the session minutes include it under its item.
ALTER TABLE agenda_activity ADD COLUMN minutes_text text;

-- Review documents of a file (terms of reference, specifications, draft
-- tender documents before publication). Uploaded by committee officers who
-- declare that they hold no bid documents, bidder submissions or prices,
-- which remain in Umucyo. They follow the file to every session.
CREATE TABLE file_document (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    institution_id      uuid        NOT NULL REFERENCES institution (id) ON DELETE RESTRICT,
    file_id             uuid        NOT NULL REFERENCES proc_file (id) ON DELETE RESTRICT,
    file_name           text        NOT NULL,
    content_type        text        NOT NULL,
    size_bytes          bigint      NOT NULL CHECK (size_bytes > 0),
    sha256              text        NOT NULL,
    content             bytea       NOT NULL,
    declared_at         timestamptz NOT NULL,
    uploaded_by         uuid        NOT NULL REFERENCES app_user (id) ON DELETE RESTRICT,
    uploaded_at         timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_file_document_institution ON file_document (institution_id);
CREATE INDEX ix_file_document_file ON file_document (file_id);
CREATE INDEX ix_file_document_uploaded_by ON file_document (uploaded_by);

ALTER TABLE file_document ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON file_document TO ptc_app
    USING (institution_id = app_current_institution())
    WITH CHECK (institution_id = app_current_institution());
-- Documents are never edited; an officer may remove one while the file is open.
GRANT SELECT, INSERT, DELETE ON file_document TO ptc_app;

INSERT INTO config_rule (institution_id, rule_key, rule_value, effective_from, reason) VALUES
(NULL, 'file.maxDocuments', '20', '2020-01-01', 'Review documents allowed per file');
