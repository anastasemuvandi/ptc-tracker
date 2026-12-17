package rw.gov.ptc.session.service;

import rw.gov.ptc.session.dto.ApologyRequest;
import rw.gov.ptc.session.dto.CheckIn;
import rw.gov.ptc.session.dto.Mark;
import rw.gov.ptc.session.entity.AbsenceApology;
import rw.gov.ptc.session.entity.CommitteeSession;

import java.util.Map;
import java.util.UUID;

/**
 * Attendance marking and absence apologies — the only writes the client may
 * queue offline. Queued writes carry the time they were captured
 * (clientRecordedAt) and the version they were based on, so a stale queued
 * mark never silently overwrites a later one.
 */
public interface AttendanceService {

    /**
     * When a session's scheduled start comes (or it opens earlier), every member
     * seated that day who has no mark yet (no apology, no absence recorded) is
     * presumed present. Officers then record the absences. Done once per session.
     */
    void presumePresent(CommitteeSession s);

    /** Presumes presence for every planned session of the current institution whose start has come; returns how many. */
    int presumeAtScheduledStart(java.time.Instant now);

    /** An officer records a member's absence; a member records their own presence by checking in. */
    Map<String, Object> mark(UUID sessionId, UUID membershipId, Mark req);

    /** The signed-in member records their own presence while the session is in progress. */
    Map<String, Object> checkIn(UUID sessionId, CheckIn req);

    /** A member's apology to the Chairperson and Secretary; timely if captured before the start. */
    AbsenceApology apologise(UUID sessionId, ApologyRequest req);
}
