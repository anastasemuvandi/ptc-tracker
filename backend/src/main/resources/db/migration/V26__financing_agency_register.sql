-- Financing agencies are the CBM's register, per institution, instead of a
-- configured list: the CBM registers each agency (a short code such as AFD
-- and its name), renames it, or deactivates it so that new contracts can no
-- longer choose it. A contract keeps the agency's code (contract.financing_agency).

CREATE TABLE financing_agency (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    institution_id  uuid        NOT NULL REFERENCES institution (id) ON DELETE RESTRICT,
    code            text        NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_-]{0,19}$'),
    name            text        NOT NULL CHECK (length(trim(name)) > 0),
    active          boolean     NOT NULL DEFAULT true,
    created_by      uuid        REFERENCES app_user (id) ON DELETE RESTRICT,
    created_at      timestamptz NOT NULL DEFAULT now(),
    version         bigint      NOT NULL DEFAULT 0,
    CONSTRAINT uq_financing_agency_code UNIQUE (institution_id, code)
);
CREATE INDEX ix_financing_agency_created_by ON financing_agency (created_by);

ALTER TABLE financing_agency ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON financing_agency TO ptc_app
    USING (institution_id = app_current_institution())
    WITH CHECK (institution_id = app_current_institution());
-- Agencies are deactivated, never deleted: contracts keep referring to them.
GRANT SELECT, INSERT, UPDATE ON financing_agency TO ptc_app;

-- Existing institutions keep the agencies they could choose until now, and
-- any code already used by one of their contracts.
INSERT INTO financing_agency (institution_id, code, name)
SELECT i.id, a.code, a.name
  FROM institution i
 CROSS JOIN (VALUES ('RDAP', 'RDAP'), ('AFD', 'Agence Française de Développement'),
                    ('KFW', 'KfW Development Bank'), ('EU', 'European Union')) AS a (code, name);
INSERT INTO financing_agency (institution_id, code, name)
SELECT DISTINCT c.institution_id, c.financing_agency, c.financing_agency
  FROM contract c
 WHERE c.financing_agency IS NOT NULL
ON CONFLICT (institution_id, code) DO NOTHING;

-- The configured list is no longer used.
DELETE FROM config_rule WHERE rule_key = 'contract.financingAgencies';
