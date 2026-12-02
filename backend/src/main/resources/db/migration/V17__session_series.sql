-- A Chairperson may plan the committee's ordinary sessions as a series:
-- chosen weekdays at one time, over a date range. This bounds how far ahead
-- one series may run.
INSERT INTO config_rule (institution_id, rule_key, rule_value, effective_from, reason) VALUES
(NULL, 'session.seriesMaxMonths', '12', '2020-01-01', 'Longest range of one series of ordinary sessions');
