-- The minutes sent with a decision are either a copy an officer uploads or
-- minutes of recommendation the system generates from the decision (one
-- layout per kind of item, starting with the ToR / tender document review
-- report), on the institution's minutes template.
ALTER TABLE request_minutes
    ADD COLUMN source text NOT NULL DEFAULT 'UPLOADED' CHECK (source IN ('UPLOADED', 'GENERATED'));
