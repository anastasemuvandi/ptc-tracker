-- Every member is presumed present once a session's scheduled start has come,
-- even before an officer opens it. A background job does it, so a presumed
-- mark may have no user behind it (recorded_by NULL).
ALTER TABLE attendance ALTER COLUMN recorded_by DROP NOT NULL;

-- When the presumption was applied (by the job at the start time, or by an
-- officer opening the session earlier); the job skips sessions already done.
ALTER TABLE committee_session ADD COLUMN attendance_presumed_at timestamptz;
UPDATE committee_session SET attendance_presumed_at = opened_at WHERE opened_at IS NOT NULL;
CREATE INDEX ix_session_presumption_due ON committee_session (scheduled_at)
    WHERE status = 'PLANNED' AND attendance_presumed_at IS NULL;
