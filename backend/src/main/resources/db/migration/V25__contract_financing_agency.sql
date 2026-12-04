-- The agency financing each contract (e.g. RDAP, AFD, KfW, EU). The CBM
-- chooses it when registering a contract, from the configured list; the
-- contracts register is grouped by it. Contracts registered before this
-- change have none until the CBM sets it.
ALTER TABLE contract ADD COLUMN financing_agency text;
CREATE INDEX ix_contract_financing_agency ON contract (financing_agency);

INSERT INTO config_rule (institution_id, rule_key, rule_value, effective_from, reason) VALUES
(NULL, 'contract.financingAgencies', '["RDAP", "AFD", "KFW", "EU"]', '2020-01-01', 'Agencies a contract may be financed by');
