-- An amendment or extension brought by a requester concerns the contract the
-- requester named, if any; when that contract is not in the register the
-- file is registered without one (it can be linked later). Files registered
-- by officers still need their contract (checked by the application), and a
-- framework evaluation always does.
ALTER TABLE proc_file DROP CONSTRAINT ck_contract_files;
ALTER TABLE proc_file ADD CONSTRAINT ck_contract_files CHECK (item_type <> 'G' OR contract_id IS NOT NULL);
