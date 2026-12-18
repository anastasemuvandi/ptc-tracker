-- A session opened by an officer before its scheduled time keeps the reason given.
ALTER TABLE committee_session ADD COLUMN early_open_reason text;
