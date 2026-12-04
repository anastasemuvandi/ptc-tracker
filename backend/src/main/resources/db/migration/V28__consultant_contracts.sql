-- Contracts are registered by the consultants, each under their own financing
-- agency (set by the CBM when registering them), no longer by the CBM. An
-- amendment or extension request names one of the consultant's agency's
-- contracts instead of a typed reference.

ALTER TABLE app_user ADD COLUMN financing_agency text;
-- The agency's code in the user's institution register; app_user rows without an
-- institution (platform administrators) are not checked.
ALTER TABLE app_user ADD CONSTRAINT fk_app_user_financing_agency
    FOREIGN KEY (institution_id, financing_agency) REFERENCES financing_agency (institution_id, code) ON DELETE RESTRICT;
CREATE INDEX ix_app_user_financing_agency ON app_user (institution_id, financing_agency);
GRANT UPDATE (financing_agency) ON app_user TO ptc_app;

ALTER TABLE ptc_request ADD COLUMN contract_id uuid REFERENCES contract (id) ON DELETE RESTRICT;
CREATE INDEX ix_ptc_request_contract ON ptc_request (contract_id);

-- Requests and the contract register are linked by the contract itself from now
-- on; older requests that typed a reference keep it.
UPDATE ptc_request r SET contract_id = (
    SELECT c.id FROM contract c
     WHERE c.institution_id = r.institution_id AND lower(trim(c.contract_ref)) = lower(trim(r.contract_ref))
     ORDER BY c.created_at LIMIT 1)
 WHERE r.contract_ref IS NOT NULL AND r.contract_id IS NULL;
