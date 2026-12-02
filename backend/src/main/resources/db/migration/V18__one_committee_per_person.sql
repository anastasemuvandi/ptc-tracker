-- A person may hold an active seat on at most this many committees of the
-- institution (institution's rule: one). Appointments beyond it are blocked.
INSERT INTO config_rule (institution_id, rule_key, rule_value, effective_from, reason) VALUES
(NULL, 'committee.maxSeatsPerPerson', '1', '2020-01-01', 'A person sits on one committee only');
