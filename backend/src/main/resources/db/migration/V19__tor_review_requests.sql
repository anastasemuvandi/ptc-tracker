-- A requester may also ask the committee to review terms of reference or a
-- draft tender document (type B). Such a request needs no supporting
-- document: the requester may still attach internal ones.
INSERT INTO config_rule (institution_id, rule_key, rule_value, effective_from, reason) VALUES
(NULL, 'request.types',                 '["B", "C", "D", "H"]', '2026-12-02', 'ToR / tender document review may be requested'),
(NULL, 'request.documentsOptionalTypes', '["B"]', '2020-01-01', 'Request types that may be submitted without supporting documents');
