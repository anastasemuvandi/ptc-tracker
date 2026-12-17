-- Before the committee's decision on a request is sent to the requester, an
-- officer attaches the signed minutes (a scanned or signed PDF or Word copy)
-- of the session that took it, declaring that it holds no bid documents,
-- bidder submissions or prices. Kept apart from the requester's own
-- documents; the requester can open it once the decision is sent.
CREATE TABLE request_minutes (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    institution_id  uuid        NOT NULL REFERENCES institution (id) ON DELETE RESTRICT,
    request_id      uuid        NOT NULL REFERENCES ptc_request (id) ON DELETE RESTRICT,
    -- The issued decision the minutes record.
    decision_id     uuid        NOT NULL REFERENCES decision (id) ON DELETE RESTRICT,
    -- The DECISION message that sent them; null until sent, then fixed.
    message_id      uuid        REFERENCES request_message (id) ON DELETE RESTRICT,
    file_name       text        NOT NULL,
    content_type    text        NOT NULL,
    size_bytes      bigint      NOT NULL CHECK (size_bytes > 0),
    sha256          text        NOT NULL,
    content         bytea       NOT NULL,
    uploaded_by     uuid        NOT NULL REFERENCES app_user (id) ON DELETE RESTRICT,
    uploaded_at     timestamptz NOT NULL DEFAULT now(),
    declared_at     timestamptz NOT NULL
);
CREATE INDEX ix_request_minutes_institution ON request_minutes (institution_id);
CREATE INDEX ix_request_minutes_request ON request_minutes (request_id);
CREATE INDEX ix_request_minutes_decision ON request_minutes (decision_id);
CREATE INDEX ix_request_minutes_message ON request_minutes (message_id);
CREATE INDEX ix_request_minutes_uploaded_by ON request_minutes (uploaded_by);
-- At most one copy waiting to be sent per request.
CREATE UNIQUE INDEX uq_request_minutes_pending ON request_minutes (request_id) WHERE message_id IS NULL;

ALTER TABLE request_minutes ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON request_minutes TO ptc_app
    USING (institution_id = app_current_institution())
    WITH CHECK (institution_id = app_current_institution());
-- Removable only before it is sent; the update only links it to the message.
GRANT SELECT, INSERT, DELETE ON request_minutes TO ptc_app;
GRANT UPDATE (message_id) ON request_minutes TO ptc_app;
