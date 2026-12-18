-- Officer work is the Chairperson's by default. The Chairperson may hand it to the
-- Vice-Chairperson or the Secretary for a period of days (Kigali dates, inclusive);
-- one delegate at a time. A delegation is never deleted: it may only be revoked.
CREATE TABLE chair_delegation (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    institution_id   uuid        NOT NULL REFERENCES institution (id) ON DELETE RESTRICT,
    committee_id     uuid        NOT NULL REFERENCES committee (id) ON DELETE RESTRICT,
    delegate_user_id uuid        NOT NULL REFERENCES app_user (id) ON DELETE RESTRICT,
    delegate_role    text        NOT NULL CHECK (delegate_role IN ('VICE_CHAIRPERSON', 'SECRETARY')),
    starts_on        date        NOT NULL,
    ends_on          date        NOT NULL CHECK (ends_on >= starts_on),
    reason           text,
    granted_by       uuid        NOT NULL REFERENCES app_user (id) ON DELETE RESTRICT,
    granted_at       timestamptz NOT NULL DEFAULT now(),
    revoked_by       uuid        REFERENCES app_user (id) ON DELETE RESTRICT,
    revoked_at       timestamptz,
    version          bigint      NOT NULL DEFAULT 0
);
CREATE INDEX ix_chair_delegation_institution ON chair_delegation (institution_id);
CREATE INDEX ix_chair_delegation_committee ON chair_delegation (committee_id, starts_on);
CREATE INDEX ix_chair_delegation_delegate ON chair_delegation (delegate_user_id);
CREATE INDEX ix_chair_delegation_granted_by ON chair_delegation (granted_by);
CREATE INDEX ix_chair_delegation_revoked_by ON chair_delegation (revoked_by);

ALTER TABLE chair_delegation ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON chair_delegation TO ptc_app
    USING (institution_id = app_current_institution())
    WITH CHECK (institution_id = app_current_institution());
GRANT SELECT, INSERT ON chair_delegation TO ptc_app;
-- Only revocation changes a delegation.
GRANT UPDATE (revoked_by, revoked_at, version) ON chair_delegation TO ptc_app;
