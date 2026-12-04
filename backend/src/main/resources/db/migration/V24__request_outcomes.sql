-- The committee answers the requester, not the CBM. On a file registered from
-- a request, an officer (Chairperson, Vice-Chairperson or Secretary) either
-- sends the outcome of the issued recommendation (approved or not approved),
-- or, without a vote, asks the requester for a clarification or for more
-- supporting documents. The requester answers those and the file goes back
-- to the committee. The requester accepts an outcome, which closes the file,
-- or first asks questions about it, which an officer answers.

CREATE TABLE request_message (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    institution_id  uuid        NOT NULL REFERENCES institution (id) ON DELETE RESTRICT,
    request_id      uuid        NOT NULL REFERENCES ptc_request (id) ON DELETE RESTRICT,
    file_id         uuid        NOT NULL REFERENCES proc_file (id) ON DELETE RESTRICT,
    -- Officers: APPROVED, NOT_APPROVED (both after an issued recommendation),
    -- CLARIFICATION_NEEDED, DOCUMENTS_NEEDED, ANSWER (to a requester's question).
    -- Requester: REPLY (to a clarification or documents request), QUESTION
    -- (about an outcome), ACCEPTED (closes the file).
    kind            text        NOT NULL CHECK (kind IN ('APPROVED', 'NOT_APPROVED', 'CLARIFICATION_NEEDED',
                                                        'DOCUMENTS_NEEDED', 'ANSWER', 'REPLY', 'QUESTION', 'ACCEPTED')),
    message         text,
    -- The issued recommendation an outcome reports.
    decision_id     uuid        REFERENCES decision (id) ON DELETE RESTRICT,
    author_id       uuid        NOT NULL REFERENCES app_user (id) ON DELETE RESTRICT,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CHECK (kind NOT IN ('APPROVED', 'NOT_APPROVED') OR decision_id IS NOT NULL),
    CHECK (kind IN ('APPROVED', 'DOCUMENTS_NEEDED', 'REPLY', 'ACCEPTED') OR length(trim(coalesce(message, ''))) > 0)
);
CREATE INDEX ix_request_message_institution ON request_message (institution_id);
CREATE INDEX ix_request_message_request ON request_message (request_id, created_at);
CREATE INDEX ix_request_message_file ON request_message (file_id);
CREATE INDEX ix_request_message_decision ON request_message (decision_id);
CREATE INDEX ix_request_message_author ON request_message (author_id);

ALTER TABLE request_message ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON request_message TO ptc_app
    USING (institution_id = app_current_institution())
    WITH CHECK (institution_id = app_current_institution());
-- The exchange is a record: messages are never edited or removed.
GRANT SELECT, INSERT ON request_message TO ptc_app;

-- Documents the requester adds when the committee asks for more: they belong
-- to that ask (a DOCUMENTS_NEEDED or CLARIFICATION_NEEDED message).
ALTER TABLE request_document ADD COLUMN message_id uuid REFERENCES request_message (id) ON DELETE RESTRICT;
CREATE INDEX ix_request_document_message ON request_document (message_id);

-- Two stages for files from a request: waiting for the requester's answer,
-- and the outcome sent to the requester (instead of submitted to the CBM).
INSERT INTO config_rule (institution_id, rule_key, rule_value, effective_from, reason) VALUES
(NULL, 'workflow.stages',
 '{"default": ["RECEIVED","SCHEDULED","UNDER_REVIEW","AWAITING_REQUESTER","RECOMMENDATION_ISSUED","SUBMITTED_TO_CBM","SENT_TO_REQUESTER","CLOSED","RETURNED_FOR_CORRECTION"]}',
 '2020-01-01', 'Files from a request are answered to the requester');
