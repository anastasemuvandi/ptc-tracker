-- A vote is open for a set period. It closes when the period ends, or earlier
-- once every eligible member has voted. A member who has not voted by then is
-- recorded as not having voted (not a vote in favour).
INSERT INTO config_rule (institution_id, rule_key, rule_value, effective_from, reason) VALUES
(NULL, 'voting.periodMinutes', '15', '2020-01-01', 'Minutes a vote stays open once the Chairperson opens it');

ALTER TABLE decision ADD COLUMN voting_closes_at timestamptz;
CREATE INDEX ix_decision_voting_closes ON decision (voting_closes_at) WHERE status = 'VOTING';
