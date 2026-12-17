-- The committee sends the requester its issued decision itself (the voted
-- recommendation), instead of an officer choosing approved or not approved,
-- which repeated the vote by hand and could contradict it. Messages sent
-- before keep their APPROVED / NOT_APPROVED kind.
ALTER TABLE request_message DROP CONSTRAINT request_message_kind_check;
ALTER TABLE request_message ADD CONSTRAINT request_message_kind_check
    CHECK (kind IN ('DECISION', 'APPROVED', 'NOT_APPROVED', 'CLARIFICATION_NEEDED',
                    'DOCUMENTS_NEEDED', 'ANSWER', 'REPLY', 'QUESTION', 'ACCEPTED'));
ALTER TABLE request_message DROP CONSTRAINT request_message_check;
ALTER TABLE request_message ADD CONSTRAINT request_message_check
    CHECK (kind NOT IN ('DECISION', 'APPROVED', 'NOT_APPROVED') OR decision_id IS NOT NULL);
ALTER TABLE request_message DROP CONSTRAINT request_message_check1;
ALTER TABLE request_message ADD CONSTRAINT request_message_check1
    CHECK (kind IN ('DECISION', 'APPROVED', 'DOCUMENTS_NEEDED', 'REPLY', 'ACCEPTED')
           OR length(trim(coalesce(message, ''))) > 0);
