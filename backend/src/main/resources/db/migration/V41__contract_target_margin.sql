-- Amendments (C) and extensions (D) must be decided before the contract ends. Their
-- target date may not go beyond the contract's completion date less this margin in
-- working days (time for the CBM's response and the addendum). With fewer working
-- days left than the margin, the target is the completion date and the file is urgent.
INSERT INTO config_rule (institution_id, rule_key, rule_value, effective_from, reason) VALUES
(NULL, 'workflow.contractMarginWorkingDays', '5', '2020-01-01', 'Working days kept before a contract ends for the CBM and the addendum');
