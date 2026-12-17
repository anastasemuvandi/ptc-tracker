-- =====================================================================
-- Committee names. The CBM keeps the institution's committee names (with
-- the short code used in session numbers) in Settings; a committee is
-- created from a name for one period. Committees sharing a name are told
-- apart by their period, and their periods never overlap: a committee
-- ends with its period (status ENDED) and the next one may start after.
-- =====================================================================

CREATE TABLE committee_name (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    institution_id      uuid        NOT NULL REFERENCES institution (id) ON DELETE RESTRICT,
    name                text        NOT NULL CHECK (length(btrim(name)) > 0),
    -- Short code in session numbers (PTCA 2026/014); shared by every committee of the name.
    code                text        NOT NULL CHECK (length(btrim(code)) > 0),
    created_by          uuid REFERENCES app_user (id) ON DELETE RESTRICT,
    created_at          timestamptz NOT NULL DEFAULT now(),
    version             bigint      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uq_committee_name_name ON committee_name (institution_id, lower(btrim(name)));
CREATE UNIQUE INDEX uq_committee_name_code ON committee_name (institution_id, code);
CREATE INDEX ix_committee_name_created_by ON committee_name (created_by);

ALTER TABLE committee_name ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON committee_name TO ptc_app
    USING (institution_id = app_current_institution())
    WITH CHECK (institution_id = app_current_institution());
-- A name nobody has used yet may be deleted.
GRANT SELECT, INSERT, UPDATE, DELETE ON committee_name TO ptc_app;

-- Existing committees: one name each (names were unique), with the
-- committee's own id, so per-name session numbering continues unbroken.
INSERT INTO committee_name (id, institution_id, name, code, created_by, created_at)
SELECT id, institution_id, name, code, created_by, created_at FROM committee;

ALTER TABLE committee ADD COLUMN name_id uuid REFERENCES committee_name (id) ON DELETE RESTRICT;
UPDATE committee SET name_id = id;
ALTER TABLE committee ALTER COLUMN name_id SET NOT NULL;
CREATE INDEX ix_committee_name_id ON committee (name_id);

-- Names and codes now repeat across the periods of a name.
DROP INDEX uq_committee_name;
ALTER TABLE committee DROP CONSTRAINT uq_committee_code;

-- A committee whose period has run its course has ENDED.
ALTER TABLE committee DROP CONSTRAINT committee_status_check;
ALTER TABLE committee ADD CONSTRAINT committee_status_check CHECK (status IN ('ACTIVE', 'ENDED', 'DISSOLVED'));

-- When a committee's period ends, its open files continue with the next
-- committee of the same name; the background job that moves them has no user.
ALTER TABLE file_reassignment ALTER COLUMN performed_by DROP NOT NULL;
