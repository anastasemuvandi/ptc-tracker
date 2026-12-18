package rw.gov.ptc.session.service;

import rw.gov.ptc.session.dto.SessionRequest;
import rw.gov.ptc.session.entity.CommitteeSession;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Session scheduling. Only the Chairperson, Vice-Chairperson or Secretary
 * of the committee may create or modify a session; the CBM cannot.
 */
public interface SessionService {

    List<Map<String, Object>> list(UUID committeeId, LocalDate from, LocalDate to);

    CommitteeSession create(SessionRequest req);

    CommitteeSession update(UUID id, SessionRequest req);

    CommitteeSession changeStatus(UUID id, String status, String reason);

    /**
     * Opens every planned session whose scheduled start has come, as an officer would: everyone is
     * presumed present except members with an apology or an absence recorded. Run every minute.
     */
    int openDue(java.time.Instant now);

    /**
     * Cancels a planned session. Its agenda items, with their planned activities and draft decisions
     * (declarations are re-made on the new item), move to the session the officer chooses (next, a named one, or one scheduled now).
     * Returns {session, movedTo:{id,sessionNumber}|null, moved}.
     */
    Map<String, Object> cancel(UUID id, rw.gov.ptc.session.dto.CancelSession req);

    /** Moves one agenda item to the next session, a chosen session or a new one. */
    Map<String, Object> moveAgendaItem(UUID sessionId, UUID itemId, rw.gov.ptc.session.dto.CancelSession req);

    /** Postpones some items of the agenda to one session: the next, a chosen one or a new one. */
    Map<String, Object> moveAgendaItems(UUID sessionId, rw.gov.ptc.session.dto.MoveAgendaItems req);

    /** Postpones the whole session (planned, or open with nothing recorded yet): it is called off and its agenda moves. */
    Map<String, Object> postpone(UUID id, rw.gov.ptc.session.dto.CancelSession req);

    Map<String, Object> view(UUID id);

    /** Members holding a seat on the session date, with attendance and apology. */
    List<Map<String, Object>> members(CommitteeSession s);

    /** Days (Africa/Kigali) on which the committee already has a session that is not cancelled. */
    java.util.Set<java.time.LocalDate> busyDays(UUID committeeId, java.time.LocalDate from, java.time.LocalDate to);
}
