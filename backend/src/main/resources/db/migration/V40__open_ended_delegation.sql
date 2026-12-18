-- A delegation may run until the Chairperson takes it back: no last day.
ALTER TABLE chair_delegation ALTER COLUMN ends_on DROP NOT NULL;
