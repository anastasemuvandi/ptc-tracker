package rw.gov.ptc.session.service.impl;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.calendar.service.WorkingDayCalendar;
import rw.gov.ptc.committee.entity.Committee;
import rw.gov.ptc.committee.enums.CommitteeStatus;
import rw.gov.ptc.committee.repository.CommitteeRepository;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Enums;
import rw.gov.ptc.common.Rows;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.config.component.ConfigKeys;
import rw.gov.ptc.config.dto.ConfigSnapshot;
import rw.gov.ptc.config.service.ConfigService;
import rw.gov.ptc.file.component.Numbering;
import rw.gov.ptc.security.Access;
import rw.gov.ptc.session.component.SessionAccess;
import rw.gov.ptc.session.dto.CancelSession;
import rw.gov.ptc.session.dto.MoveAgendaItems;
import rw.gov.ptc.session.dto.SessionRequest;
import rw.gov.ptc.session.entity.CommitteeSession;
import rw.gov.ptc.session.enums.SessionKind;
import rw.gov.ptc.session.enums.SessionStatus;
import rw.gov.ptc.session.enums.ActivityStatus;
import rw.gov.ptc.session.repository.AgendaActivityRepository;
import rw.gov.ptc.session.service.ActivityService;
import rw.gov.ptc.session.service.AttendanceService;
import rw.gov.ptc.session.repository.CommitteeSessionRepository;
import rw.gov.ptc.session.service.SessionService;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class SessionServiceImpl implements SessionService {


    private final CommitteeSessionRepository sessions;
    private final CommitteeRepository committees;
    private final SessionAccess sessionAccess;
    private final Numbering numbering;
    private final ConfigService config;
    private final WorkingDayCalendar calendar;
    private final AuditService audit;
    private final Access access;
    private final JdbcTemplate jdbc;
    private final ActivityService activities;
    private final AgendaActivityRepository activityRepo;
    private final AttendanceService attendance;
    private final rw.gov.ptc.notification.service.NotificationService notifications;

    private final rw.gov.ptc.decision.service.DecisionService decisionService;
    private final rw.gov.ptc.session.service.AgendaService agendaService;

    public SessionServiceImpl(CommitteeSessionRepository sessions, CommitteeRepository committees,
                          SessionAccess sessionAccess, Numbering numbering, ConfigService config,
                          WorkingDayCalendar calendar, AuditService audit, Access access, JdbcTemplate jdbc,
                          ActivityService activities, AgendaActivityRepository activityRepo, AttendanceService attendance,
                              rw.gov.ptc.notification.service.NotificationService notifications,
                              rw.gov.ptc.decision.service.DecisionService decisionService,
                              @org.springframework.context.annotation.Lazy rw.gov.ptc.session.service.AgendaService agendaService) {
        this.agendaService = agendaService;
        this.decisionService = decisionService;
        this.notifications = notifications;
        this.attendance = attendance;
        this.activities = activities;
        this.activityRepo = activityRepo;
        this.sessions = sessions;
        this.committees = committees;
        this.sessionAccess = sessionAccess;
        this.numbering = numbering;
        this.config = config;
        this.calendar = calendar;
        this.audit = audit;
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public List<Map<String, Object>> list(UUID committeeId, LocalDate from, LocalDate to) {
        StringBuilder sql = new StringBuilder("""
                SELECT s.id, s.committee_id, c.code AS committee_code, c.name AS committee_name, s.session_number,
                       s.kind, s.scheduled_at, s.location, s.status, s.short_notice,
                       (SELECT count(*) FROM agenda_item a WHERE a.session_id = s.id) AS agenda_count
                  FROM committee_session s JOIN committee c ON c.id = s.committee_id WHERE 1 = 1
                """);
        List<Object> args = new ArrayList<>();
        if (!access.canReadAllCommittees()) {
            List<UUID> mine = access.principal().committees().stream().map(g -> g.committeeId()).toList();
            if (mine.isEmpty()) {
                return List.of();
            }
            sql.append(" AND s.committee_id = ANY(?)");
            args.add(mine.toArray(new UUID[0]));
        }
        if (committeeId != null) { sql.append(" AND s.committee_id = ?"); args.add(committeeId); }
        if (from != null) { sql.append(" AND s.scheduled_at >= ?"); args.add(java.sql.Timestamp.from(Time.startOfDay(from))); }
        if (to != null) { sql.append(" AND s.scheduled_at < ?"); args.add(java.sql.Timestamp.from(Time.startOfDay(to.plusDays(1)))); }
        sql.append(" ORDER BY s.scheduled_at DESC");
        return Rows.camel(jdbc.queryForList(sql.toString(), args.toArray()));
    }

    /** The earliest start that respects the notice period if convened now. */
    Instant earliestWithoutShortNotice(SessionKind kind, Instant convenedAt, ConfigSnapshot cfg) {
        if (kind == SessionKind.EXTRAORDINARY) {
            return convenedAt.plus(Duration.ofHours(cfg.getInt(ConfigKeys.NOTICE_EXTRAORDINARY_HOURS)));
        }
        LocalDate day = calendar.addWorkingDays(Time.localDate(convenedAt), cfg.getInt(ConfigKeys.NOTICE_ORDINARY_WORKING_DAYS));
        return Time.startOfDay(day);
    }

    private void applyNotice(CommitteeSession s, String reason, ConfigSnapshot cfg) {
        Instant earliest = earliestWithoutShortNotice(s.kind, s.convenedAt, cfg);
        s.shortNotice = s.scheduledAt.isBefore(earliest);
        if (s.shortNotice) {
            if (reason == null || reason.isBlank()) {
                throw ApiException.rule("session.short_notice_reason_required",
                        "This session is inside the notice period: record why short notice was given",
                        Map.of("earliestWithoutShortNotice", earliest.toString()));
            }
            s.shortNoticeReason = reason.trim();
        } else {
            s.shortNoticeReason = null;
        }
    }

    @Override
    @Transactional
    public CommitteeSession create(SessionRequest req) {
        if (req.committeeId() == null) {
            throw ApiException.badRequest("session.committee_required", "Choose the committee");
        }
        access.requireActingChair(req.committeeId());
        Committee c = committees.findById(req.committeeId()).orElseThrow(() -> ApiException.notFound("Committee"));
        if (c.status != CommitteeStatus.ACTIVE) {
            throw ApiException.rule("committee.inactive", "The committee is dissolved");
        }
        SessionKind kind = Enums.parse(SessionKind.class, req.kind());
        if (kind == null || req.scheduledAt() == null) {
            throw ApiException.badRequest("session.invalid", "Kind and date/time are required");
        }
        ConfigSnapshot cfg = config.snapshot();
        CommitteeSession s = new CommitteeSession();
        s.committeeId = c.id;
        s.kind = kind;
        s.scheduledAt = req.scheduledAt();
        s.location = req.location();
        s.convenedAt = Instant.now();
        applyNotice(s, req.shortNoticeReason(), cfg);
        requireWithinPeriod(c.id, s.scheduledAt);
        requireFreeDay(c.id, s.scheduledAt, null);
        int year = Time.localDate(s.scheduledAt).getYear();
        // Numbered per committee name and year: the committees of one name share the code (PTCA 2026/014).
        s.sessionNumber = "%s %d/%03d".formatted(c.code, year, numbering.next("SESSION:" + c.nameId + ":" + year));
        s.committeeSize = c.size;
        s.configSnapshot = cfg.json();
        s.createdBy = access.userId();
        sessions.saveAndFlush(s);
        audit.created("committee_session", s.id, s);
        // Recommendations not adopted earlier, with no later session to go to yet, come to this one.
        agendaService.carryNotAdopted(s.id);
        return s;
    }

    /** A committee meets within its period; after it, the next committee of the same name does. */
    private void requireWithinPeriod(UUID committeeId, Instant at) {
        List<Map<String, Object>> p = jdbc.queryForList("""
                SELECT starts_on, coalesce(closed_on, ends_on) AS ends_on FROM committee_period
                 WHERE committee_id = ? ORDER BY starts_on DESC LIMIT 1
                """, committeeId);
        if (p.isEmpty()) {
            return;
        }
        LocalDate day = Time.localDate(at);
        LocalDate from = ((java.sql.Date) p.get(0).get("starts_on")).toLocalDate();
        LocalDate to = ((java.sql.Date) p.get(0).get("ends_on")).toLocalDate();
        if (day.isBefore(from) || day.isAfter(to)) {
            throw ApiException.rule("session.outside_period", "The session must fall within the committee period",
                    Map.of("from", from.toString(), "to", to.toString()));
        }
    }

    /**
     * A committee holds at most one session a day (Africa/Kigali), whatever its kind;
     * cancelled sessions do not count. Creations for one committee are serialised by a
     * transaction-scoped advisory lock so that two officers cannot both take the same day.
     */
    private void requireFreeDay(UUID committeeId, Instant at, UUID exceptSessionId) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext('session-day:' || ?))", committeeId.toString());
        LocalDate day = Time.localDate(at);
        List<String> taken = jdbc.queryForList("""
                SELECT session_number FROM committee_session
                 WHERE committee_id = ? AND status <> 'CANCELLED'
                   AND (scheduled_at AT TIME ZONE 'Africa/Kigali')::date = ?
                   AND id IS DISTINCT FROM ?
                 ORDER BY scheduled_at LIMIT 1
                """, String.class, committeeId, day, exceptSessionId);
        if (!taken.isEmpty()) {
            throw ApiException.rule("session.same_day", "The committee already has a session on that day",
                    Map.of("sessionNumber", taken.get(0), "date", day.toString()));
        }
    }

    @Override
    public java.util.Set<LocalDate> busyDays(UUID committeeId, LocalDate from, LocalDate to) {
        return new java.util.HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT (scheduled_at AT TIME ZONE 'Africa/Kigali')::date FROM committee_session
                 WHERE committee_id = ? AND status <> 'CANCELLED'
                   AND (scheduled_at AT TIME ZONE 'Africa/Kigali')::date BETWEEN ? AND ?
                """, LocalDate.class, committeeId, from, to));
    }

    @Override
    @Transactional
    public CommitteeSession update(UUID id, SessionRequest req) {
        CommitteeSession s = sessionAccess.forActingChair(id);
        if (s.status != SessionStatus.PLANNED) {
            throw ApiException.rule("session.not_planned", "Only planned sessions can be rescheduled");
        }
        if (req.version() != null && !req.version().equals(s.version)) {
            throw ApiException.conflict("concurrent_modification", "Reload and try again");
        }
        var before = audit.snapshot(s);
        boolean reschedule = false;
        if (req.kind() != null) {
            SessionKind kind = Enums.parse(SessionKind.class, req.kind());
            if (kind == null) {
                throw ApiException.badRequest("session.invalid", "Unknown kind");
            }
            reschedule |= kind != s.kind;
            s.kind = kind;
        }
        if (req.scheduledAt() != null && !req.scheduledAt().equals(s.scheduledAt)) {
            requireWithinPeriod(s.committeeId, req.scheduledAt());
            requireFreeDay(s.committeeId, req.scheduledAt(), s.id);
            s.scheduledAt = req.scheduledAt();
            reschedule = true;
        }
        if (req.location() != null) s.location = req.location();
        if (reschedule) {
            // Rescheduling re-convenes the members: notice runs from now.
            s.convenedAt = Instant.now();
            applyNotice(s, req.shortNoticeReason() != null ? req.shortNoticeReason() : s.shortNoticeReason,
                    config.fromStored(s.configSnapshot));
        } else if (req.shortNoticeReason() != null && s.shortNotice) {
            s.shortNoticeReason = req.shortNoticeReason();
        }
        sessions.saveAndFlush(s);
        audit.updated("committee_session", s.id, before, s);
        return s;
    }

    @Override
    @Transactional
    public CommitteeSession changeStatus(UUID id, String status, String reason) {
        CommitteeSession s = sessionAccess.forActingChair(id);
        var before = audit.snapshot(s);
        switch (status == null ? "" : status) {
            case "IN_PROGRESS" -> {
                if (s.status != SessionStatus.PLANNED) throw invalidTransition(s, status);
                openEarly(s, reason);
                s.openedAt = Instant.now();
                // Everyone is present unless they apologised or an officer records an absence.
                attendance.presumePresent(s);
                endPrevious(s);
            }
            case "HELD" -> {
                if (s.status != SessionStatus.IN_PROGRESS && s.status != SessionStatus.PLANNED) throw invalidTransition(s, status);
                // A vote under way closes at the end of its period, or once everyone eligible has voted.
                Integer voting = jdbc.queryForObject(
                        "SELECT count(*) FROM decision WHERE session_id = ? AND status = 'VOTING'", Integer.class, s.id);
                if (voting != null && voting > 0) {
                    throw ApiException.rule("session.voting_open", "Wait for the vote under way to close",
                            Map.of("count", voting));
                }
                long unrecorded = activityRepo.countBySessionIdAndStatus(s.id, ActivityStatus.PLANNED);
                if (unrecorded > 0) {
                    throw ApiException.rule("session.activities_unrecorded",
                            "Record every activity as completed or not completed before closing the session",
                            Map.of("count", unrecorded));
                }
                if (s.openedAt == null) {
                    openEarly(s, reason);
                    s.openedAt = Instant.now();
                    attendance.presumePresent(s);
                }
                s.closedAt = Instant.now();
            }
            case "CANCELLED" -> {
                if (s.status != SessionStatus.PLANNED) throw invalidTransition(s, status);
                // An agenda is never dropped: cancel through cancel(), saying where it goes.
                if (Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM agenda_item WHERE session_id = ?)", Boolean.class, s.id))) {
                    throw ApiException.rule("session.agenda_to_move", "Say where the agenda of the cancelled session goes");
                }
            }
            default -> throw ApiException.badRequest("session.invalid_status", "Unknown status");
        }
        s.status = SessionStatus.valueOf(status);
        sessions.saveAndFlush(s);
        audit.record("STATUS_CHANGE", "committee_session", s.id, before, s);
        if (s.status == SessionStatus.HELD) {
            // Recommendations not adopted go to the committee's next session, to be voted on again.
            nextSession(s).ifPresent(n -> agendaService.carryNotAdopted(n.id));
        }
        return s;
    }

    @Override
    @Transactional
    public int openDue(Instant now) {
        List<CommitteeSession> due = sessions.findByStatusAndScheduledAtLessThanEqual(SessionStatus.PLANNED, now);
        for (CommitteeSession s : due) {
            var before = audit.snapshot(s);
            s.status = SessionStatus.IN_PROGRESS;
            s.openedAt = now;
            attendance.presumePresent(s);
            sessions.saveAndFlush(s);
            audit.record("SESSION_OPENED_AT_START", "committee_session", s.id, before, s);
            endPrevious(s);
        }
        return due.size();
    }

    @Override
    @Transactional
    public Map<String, Object> cancel(UUID id, CancelSession req) {
        return end(id, req, false);
    }

    @Override
    @Transactional
    public Map<String, Object> postpone(UUID id, CancelSession req) {
        return end(id, req, true);
    }

    /**
     * Cancels a session, or postpones it: its agenda moves to the session the officer names. A planned session can
     * be cancelled or postponed; an open one only postponed, and only while none of its business has been done.
     */
    private Map<String, Object> end(UUID id, CancelSession req, boolean postpone) {
        CommitteeSession s = sessionAccess.forActingChair(id);
        if (!(s.status == SessionStatus.PLANNED || (postpone && s.status == SessionStatus.IN_PROGRESS))) {
            throw invalidTransition(s, "CANCELLED");
        }
        if (postpone && (req == null || req.reason() == null || req.reason().isBlank())) {
            throw ApiException.badRequest("session.postpone_reason_required", "Say why the session is postponed");
        }
        if (s.status == SessionStatus.IN_PROGRESS && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM agenda_activity WHERE session_id = ? AND status <> 'PLANNED')
                    OR EXISTS (SELECT 1 FROM decision WHERE session_id = ? AND status <> 'DRAFT')
                """, Boolean.class, s.id, s.id))) {
            throw ApiException.rule("session.postpone_started",
                    "Business of this session has already been recorded: postpone the remaining items instead");
        }
        String mode = req == null || req.agenda() == null ? "" : req.agenda();
        boolean hasAgenda = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM agenda_item WHERE session_id = ? AND status <> 'DEFERRED')", Boolean.class, s.id));
        if (postpone && !hasAgenda) {
            throw ApiException.rule("session.nothing_to_postpone", "The session has no agenda to postpone: cancel it instead");
        }
        // Where the agenda goes, checked before anything changes.
        CommitteeSession target = hasAgenda ? resolveTarget(s, mode, req == null ? null : req.targetSessionId(),
                req == null ? null : req.newSession()) : null;
        var before = audit.snapshot(s);
        s.status = SessionStatus.CANCELLED;
        sessions.saveAndFlush(s);
        audit.record("STATUS_CHANGE", "committee_session", s.id, before,
                Map.of("status", "CANCELLED", "reason", req == null || req.reason() == null ? "" : req.reason().trim(),
                        "agenda", hasAgenda ? mode : "NONE", "postponed", postpone));
        if (hasAgenda && "NEW_SESSION".equals(mode)) {
            // Scheduled after the cancellation, so that the day it frees can be taken again.
            target = createLike(s, req.newSession());
        }
        int moved = target == null ? 0 : moveAgenda(s, target);
        // Members are told, with where the agenda went.
        String day = Time.localDate(s.scheduledAt).toString();
        for (UUID member : jdbc.queryForList(
                "SELECT user_id FROM committee_membership WHERE committee_id = ? AND status = 'ACTIVE'", UUID.class, s.committeeId)) {
            if (target == null) {
                notifications.notify(member, "SESSION_CANCELLED", List.of(s.sessionNumber, day), "/sessions/" + s.id,
                        "committee_session", s.id, "SESSION_CANCELLED:" + s.id);
            } else {
                notifications.notify(member, postpone ? "SESSION_POSTPONED" : "SESSION_CANCELLED_MOVED",
                        List.of(s.sessionNumber, day, target.sessionNumber,
                        Time.localDate(target.scheduledAt).toString()), "/sessions/" + target.id,
                        "committee_session", s.id, "SESSION_CANCELLED:" + s.id);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session", s);
        out.put("movedTo", target == null ? null : Map.of("id", target.id, "sessionNumber", target.sessionNumber));
        out.put("moved", moved);
        return out;
    }

    /**
     * Moves every agenda item of {@code from} to the end of {@code to}'s agenda, with its activities and draft
     * decision. A file already on {@code to}'s agenda keeps that item and gains the activities it did not have.
     * Declarations of interest are never altered: an item that has some stays on the cancelled session's record
     * and the file gets a new item on {@code to}, where members declare again.
     */
    private int moveAgenda(CommitteeSession from, CommitteeSession to) {
        int moved = 0;
        for (UUID itemId : jdbc.queryForList(
                "SELECT id FROM agenda_item WHERE session_id = ? AND status <> 'DEFERRED' ORDER BY position", UUID.class, from.id)) {
            moveItem(itemId, from, to);
            moved++;
        }
        return moved;
    }

    /**
     * Moves one agenda item of {@code from} to the end of {@code to}'s agenda, with its activities and draft
     * decision, and returns the item that carries it on {@code to}. A file already on {@code to}'s agenda keeps that
     * item and gains the activities it did not have. Declarations of interest are never altered: an item that has
     * some stays, deferred, on {@code from}'s record and the file gets a new item on {@code to}.
     */
    private UUID moveItem(UUID itemId, CommitteeSession from, CommitteeSession to) {
        UUID fileId = jdbc.queryForObject("SELECT file_id FROM agenda_item WHERE id = ?", UUID.class, itemId);
        UUID existing = fileId == null ? null : jdbc.queryForList(
                "SELECT id FROM agenda_item WHERE session_id = ? AND file_id = ?", UUID.class, to.id, fileId)
                .stream().findFirst().orElse(null);
        if (existing != null) {
            jdbc.update("""
                    DELETE FROM agenda_activity a WHERE a.agenda_item_id = ? AND EXISTS (
                        SELECT 1 FROM agenda_activity b WHERE b.agenda_item_id = ? AND b.activity_code = a.activity_code)
                    """, itemId, existing);
            jdbc.update("UPDATE agenda_activity SET agenda_item_id = ?, session_id = ?, version = version + 1 WHERE agenda_item_id = ?",
                    existing, to.id, itemId);
            boolean hasDecision = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM decision WHERE agenda_item_id = ?)", Boolean.class, itemId));
            boolean targetHasDecision = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM decision WHERE agenda_item_id = ?)", Boolean.class, existing));
            if (hasDecision && !targetHasDecision) {
                jdbc.update("UPDATE decision SET agenda_item_id = ?, session_id = ? WHERE agenda_item_id = ?", existing, to.id, itemId);
            }
            retire(itemId);
            audit.record("AGENDA_MOVED", "agenda_item", existing, Map.of("sessionId", from.id, "agendaItemId", itemId),
                    Map.of("sessionId", to.id, "agendaItemId", existing, "merged", true));
            return existing;
        }
        Integer position = jdbc.queryForObject(
                "SELECT coalesce(max(position), 0) + 1 FROM agenda_item WHERE session_id = ?", Integer.class, to.id);
        boolean declared = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM coi_declaration WHERE agenda_item_id = ?)", Boolean.class, itemId));
        UUID target = itemId;
        if (declared) {
            // Declarations are never altered: they stay, with their item, on the source session's record,
            // and the file gets a new item where members declare again.
            target = rw.gov.ptc.common.Ids.newId();
            jdbc.update("""
                    INSERT INTO agenda_item (id, institution_id, session_id, file_id, item_type, position, admin_kind, admin_note)
                    SELECT ?, institution_id, ?, file_id, item_type, ?, admin_kind, admin_note FROM agenda_item WHERE id = ?
                    """, target, to.id, position, itemId);
            jdbc.update("UPDATE agenda_activity SET agenda_item_id = ?, session_id = ?, version = version + 1 WHERE agenda_item_id = ?",
                    target, to.id, itemId);
            jdbc.update("UPDATE decision SET agenda_item_id = ?, session_id = ? WHERE agenda_item_id = ?", target, to.id, itemId);
            retire(itemId);
        } else {
            jdbc.update("UPDATE agenda_item SET session_id = ?, position = ?, version = version + 1 WHERE id = ?",
                    to.id, position, itemId);
            jdbc.update("UPDATE agenda_activity SET session_id = ?, version = version + 1 WHERE agenda_item_id = ?", to.id, itemId);
            jdbc.update("UPDATE decision SET session_id = ? WHERE agenda_item_id = ?", to.id, itemId);
        }
        audit.record("AGENDA_MOVED", "agenda_item", target, Map.of("sessionId", from.id, "agendaItemId", itemId),
                Map.of("sessionId", to.id, "agendaItemId", target));
        return target;
    }

    /** Removes an item that was emptied by a move, or, when declarations or a decision point at it, marks it deferred. */
    private void retire(UUID itemId) {
        boolean referenced = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM coi_declaration WHERE agenda_item_id = ?)
                    OR EXISTS (SELECT 1 FROM decision WHERE agenda_item_id = ?)
                """, Boolean.class, itemId, itemId));
        if (referenced) {
            jdbc.update("UPDATE agenda_item SET status = 'DEFERRED', version = version + 1 WHERE id = ?", itemId);
        } else {
            jdbc.update("DELETE FROM agenda_item WHERE id = ?", itemId);
        }
    }

    /** The session an agenda (or one item of it) goes to, checked before anything changes; null for a new session. */
    private CommitteeSession resolveTarget(CommitteeSession s, String mode, UUID targetSessionId, SessionRequest newSession) {
        switch (mode == null ? "" : mode) {
            case "NEXT":
                return jdbc.queryForList("""
                        SELECT id FROM committee_session
                         WHERE committee_id = ? AND id <> ? AND status IN ('PLANNED', 'IN_PROGRESS') AND scheduled_at >= ?
                         ORDER BY scheduled_at LIMIT 1
                        """, UUID.class, s.committeeId, s.id,
                                java.sql.Timestamp.from(Instant.now().minus(java.time.Duration.ofHours(12))))
                        .stream().findFirst().flatMap(sessions::findById)
                        .orElseThrow(() -> ApiException.rule("session.no_next_session",
                                "The committee has no upcoming session: choose another or schedule one"));
            case "SESSION": {
                CommitteeSession target = targetSessionId == null ? null : sessions.findById(targetSessionId).orElse(null);
                if (target == null || target.id.equals(s.id) || !target.committeeId.equals(s.committeeId)
                        || (target.status != SessionStatus.PLANNED && target.status != SessionStatus.IN_PROGRESS)) {
                    throw ApiException.rule("session.invalid_target", "Choose a planned or open session of the same committee");
                }
                return target;
            }
            case "NEW_SESSION":
                if (newSession == null || newSession.scheduledAt() == null) {
                    throw ApiException.badRequest("session.invalid", "Give the new session's date and time");
                }
                return null;
            default:
                throw ApiException.badRequest("session.agenda_destination_required", "Say where the agenda goes");
        }
    }

    private CommitteeSession createLike(CommitteeSession s, SessionRequest n) {
        return create(new SessionRequest(s.committeeId, n.kind() == null ? s.kind.name() : n.kind(), n.scheduledAt(),
                n.location() == null ? s.location : n.location(), n.shortNoticeReason(), null, null, null));
    }

    @Override
    @Transactional
    public Map<String, Object> moveAgendaItem(UUID sessionId, UUID itemId, CancelSession req) {
        return moveAgendaItems(sessionId, new MoveAgendaItems(List.of(itemId), req == null ? null : req.agenda(),
                req == null ? null : req.targetSessionId(), req == null ? null : req.newSession(), req == null ? null : req.reason()));
    }

    @Override
    @Transactional
    public Map<String, Object> moveAgendaItems(UUID sessionId, MoveAgendaItems req) {
        CommitteeSession s = sessionAccess.forActingChair(sessionId);
        SessionAccess.requireOpen(s);
        if (req == null || req.itemIds() == null || req.itemIds().isEmpty()) {
            throw ApiException.badRequest("agenda.items_required", "Choose the agenda items to postpone");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (UUID itemId : new LinkedHashSet<>(req.itemIds())) {
            Map<String, Object> item = jdbc.queryForList("""
                    SELECT a.id, p.file_number, coalesce(a.admin_note, a.admin_kind) AS admin_label, d.status AS decision_status
                      FROM agenda_item a LEFT JOIN proc_file p ON p.id = a.file_id
                      LEFT JOIN decision d ON d.agenda_item_id = a.id
                     WHERE a.id = ? AND a.session_id = ? AND a.status <> 'DEFERRED'
                    """, itemId, s.id).stream().findFirst().orElseThrow(() -> ApiException.notFound("Agenda item"));
            if (item.get("decision_status") != null && !"DRAFT".equals(item.get("decision_status"))) {
                throw ApiException.rule("agenda.move_decision", "Voting on this item has started: it can no longer be moved");
            }
            if (Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM agenda_activity WHERE agenda_item_id = ? AND status <> 'PLANNED')", Boolean.class, itemId))) {
                throw ApiException.rule("agenda.move_recorded",
                        "Activities of this item are already recorded: carry the unfinished ones over instead");
            }
            items.add(item);
        }
        CommitteeSession target = resolveTarget(s, req.agenda(), req.targetSessionId(), req.newSession());
        if (target == null) {
            target = createLike(s, req.newSession());
        }
        List<UUID> movedItems = new ArrayList<>();
        List<UUID> members = jdbc.queryForList(
                "SELECT user_id FROM committee_membership WHERE committee_id = ? AND status = 'ACTIVE'", UUID.class, s.committeeId);
        for (Map<String, Object> item : items) {
            UUID itemId = (UUID) item.get("id");
            UUID movedItem = moveItem(itemId, s, target);
            movedItems.add(movedItem);
            // Members are told the item changed session.
            String label = item.get("file_number") != null ? (String) item.get("file_number")
                    : item.get("admin_label") != null ? (String) item.get("admin_label") : "";
            for (UUID member : members) {
                notifications.notify(member, "AGENDA_ITEM_MOVED", List.of(label, s.sessionNumber, target.sessionNumber,
                        Time.localDate(target.scheduledAt).toString()), "/sessions/" + target.id,
                        "agenda_item", movedItem, "AGENDA_ITEM_MOVED:" + itemId + ":" + target.id);
            }
        }
        if (req.reason() != null && !req.reason().isBlank()) {
            audit.record("AGENDA_POSTPONED", "committee_session", s.id, null,
                    Map.of("items", movedItems, "targetSessionId", target.id, "reason", req.reason().trim()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("movedTo", Map.of("id", target.id, "sessionNumber", target.sessionNumber));
        out.put("moved", movedItems.size());
        out.put("agendaItemId", movedItems.get(0));
        return out;
    }

    /**
     * When a session opens, the committee's earlier session still in progress ends. Its votes under way are closed and
     * counted; items not yet worked on (no activity recorded, no vote) move to the new session; activities left
     * unrecorded are recorded as not completed, so they are offered for carry-over.
     */
    private void endPrevious(CommitteeSession next) {
        List<CommitteeSession> open = jdbc.queryForList("""
                SELECT id FROM committee_session
                 WHERE committee_id = ? AND id <> ? AND status = 'IN_PROGRESS' AND scheduled_at <= ?
                 ORDER BY scheduled_at
                """, UUID.class, next.committeeId, next.id, java.sql.Timestamp.from(next.scheduledAt))
                .stream().map(id -> sessions.findById(id).orElseThrow()).toList();
        if (open.isEmpty()) {
            return;
        }
        List<UUID> members = jdbc.queryForList(
                "SELECT user_id FROM committee_membership WHERE committee_id = ? AND status = 'ACTIVE'", UUID.class, next.committeeId);
        for (CommitteeSession prev : open) {
            var before = audit.snapshot(prev);
            decisionService.closeOpenVotes(prev.id);
            List<Map<String, Object>> untouched = jdbc.queryForList("""
                    SELECT a.id, p.file_number, coalesce(a.admin_note, a.admin_kind) AS admin_label
                      FROM agenda_item a LEFT JOIN proc_file p ON p.id = a.file_id
                     WHERE a.session_id = ? AND a.status <> 'DEFERRED'
                       AND NOT EXISTS (SELECT 1 FROM agenda_activity x WHERE x.agenda_item_id = a.id AND x.status <> 'PLANNED')
                       AND NOT EXISTS (SELECT 1 FROM decision d WHERE d.agenda_item_id = a.id AND d.status <> 'DRAFT')
                     ORDER BY a.position
                    """, prev.id);
            List<UUID> moved = new ArrayList<>();
            for (Map<String, Object> item : untouched) {
                UUID itemId = (UUID) item.get("id");
                UUID movedItem = moveItem(itemId, prev, next);
                moved.add(movedItem);
                String label = item.get("file_number") != null ? (String) item.get("file_number")
                        : item.get("admin_label") != null ? (String) item.get("admin_label") : "";
                for (UUID member : members) {
                    notifications.notify(member, "AGENDA_ITEM_MOVED", List.of(label, prev.sessionNumber, next.sessionNumber,
                            Time.localDate(next.scheduledAt).toString()), "/sessions/" + next.id,
                            "agenda_item", movedItem, "AGENDA_ITEM_MOVED:" + itemId + ":" + next.id);
                }
            }
            int unfinished = jdbc.update("""
                    UPDATE agenda_activity SET status = 'NOT_COMPLETED', note = ?, recorded_at = now(), version = version + 1
                     WHERE session_id = ? AND status = 'PLANNED'
                    """, "Not completed: the session ended when session " + next.sessionNumber + " opened", prev.id);
            prev.status = SessionStatus.HELD;
            prev.closedAt = Instant.now();
            sessions.saveAndFlush(prev);
            audit.record("SESSION_ENDED_BY_NEXT", "committee_session", prev.id, before,
                    Map.of("status", "HELD", "nextSessionId", next.id, "movedItems", moved, "unfinishedActivities", unfinished));
        }
        // Recommendations not adopted in the ended sessions come to this one.
        agendaService.carryNotAdopted(next.id);
    }

    /** The committee's next planned or open session after this one. */
    private java.util.Optional<CommitteeSession> nextSession(CommitteeSession s) {
        return jdbc.queryForList("""
                SELECT id FROM committee_session
                 WHERE committee_id = ? AND id <> ? AND status IN ('PLANNED', 'IN_PROGRESS') AND scheduled_at >= ?
                 ORDER BY scheduled_at LIMIT 1
                """, UUID.class, s.committeeId, s.id, java.sql.Timestamp.from(s.scheduledAt))
                .stream().findFirst().flatMap(sessions::findById);
    }

    /** Opening before the scheduled time is the officer's choice, and needs a reason; at the time it opens by itself. */
    private static void openEarly(CommitteeSession s, String reason) {
        if (Instant.now().isBefore(s.scheduledAt)) {
            // Only on the day of the session (Kigali): earlier, postpone or reschedule it instead.
            if (!Time.today().equals(Time.localDate(s.scheduledAt))) {
                throw ApiException.rule("session.early_open_other_day", "A session can be opened early only on its day",
                        Map.of("date", Time.localDate(s.scheduledAt).toString()));
            }
            if (reason == null || reason.isBlank()) {
                throw ApiException.badRequest("session.early_open_reason_required",
                        "Say why the session opens before its scheduled time");
            }
            s.earlyOpenReason = reason.trim();
        }
    }

    private static ApiException invalidTransition(CommitteeSession s, String to) {
        return ApiException.rule("session.invalid_transition", "A " + s.status.name().toLowerCase()
                + " session cannot become " + to.toLowerCase(), Map.of("from", s.status, "to", to));
    }

    // ----------------------------------------------------------------- view

    @Override
    public Map<String, Object> view(UUID id) {
        CommitteeSession s = sessionAccess.readable(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session", s);
        out.put("committee", Rows.camel(jdbc.queryForMap("SELECT id, name, code, size FROM committee WHERE id = ?", s.committeeId)));
        out.put("agenda", Rows.camel(jdbc.queryForList("""
                SELECT a.id, a.position, a.item_type, a.file_id, p.file_number, p.title, p.tender_ref, a.admin_kind,
                       a.admin_note, a.status, d.id AS decision_id, d.status AS decision_status
                  FROM agenda_item a LEFT JOIN proc_file p ON p.id = a.file_id
                  LEFT JOIN decision d ON d.agenda_item_id = a.id
                 WHERE a.session_id = ? ORDER BY a.position
                """, id)));
        List<Map<String, Object>> planned = activities.forSession(id);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> agenda = (List<Map<String, Object>>) out.get("agenda");
        for (Map<String, Object> item : agenda) {
            item.put("activities", planned.stream().filter(a -> item.get("id").equals(a.get("agendaItemId"))).toList());
        }
        List<Map<String, Object>> members = members(s);
        out.put("members", members);
        out.put("quorum", sessionAccess.quorum(s));
        out.put("myRole", access.committeeRole(s.committeeId).map(Enum::name).orElse(null));
        out.put("myApology", members.stream().filter(m -> access.userId().equals(m.get("userId")))
                .findFirst().map(m -> m.get("apology")).orElse(null));
        // Signed minutes attached for decisions taken in this session, to send them to requesters.
        out.put("signedMinutes", Rows.camel(jdbc.queryForList("""
                SELECT m.id, m.file_name, m.size_bytes, m.uploaded_at, u.full_name AS uploaded_by_name,
                       msg.created_at AS sent_at, d.file_id, p.file_number, r.request_number
                  FROM request_minutes m JOIN decision d ON d.id = m.decision_id
                  JOIN app_user u ON u.id = m.uploaded_by
                  JOIN ptc_request r ON r.id = m.request_id
                  LEFT JOIN proc_file p ON p.id = d.file_id
                  LEFT JOIN request_message msg ON msg.id = m.message_id
                 WHERE d.session_id = ? ORDER BY p.file_number, m.uploaded_at
                """, id)));
        return out;
    }

    @Override
    public List<Map<String, Object>> members(CommitteeSession s) {
        LocalDate day = Time.localDate(s.scheduledAt);
        List<Map<String, Object>> rows = Rows.camel(jdbc.queryForList("""
                SELECT m.id AS membership_id, m.user_id, u.full_name, m.role,
                       a.status AS attendance_status, a.version AS attendance_version, a.recorded_at,
                       a.client_recorded_at, ap.kind AS apology_kind, ap.reason AS apology_reason,
                       ap.timely AS apology_timely, ap.submitted_at AS apology_submitted_at
                  FROM committee_membership m JOIN app_user u ON u.id = m.user_id
                  LEFT JOIN attendance a ON a.session_id = ? AND a.membership_id = m.id
                  LEFT JOIN absence_apology ap ON ap.session_id = ? AND ap.user_id = m.user_id
                 WHERE m.committee_id = ? AND m.term_start <= ? AND m.term_end >= ?
                   AND (m.status = 'ACTIVE' OR m.ended_at > ?)
                 ORDER BY CASE m.role WHEN 'CHAIRPERSON' THEN 1 WHEN 'VICE_CHAIRPERSON' THEN 2
                                      WHEN 'SECRETARY' THEN 3 ELSE 4 END, u.full_name
                """, s.id, s.id, s.committeeId, java.sql.Date.valueOf(day), java.sql.Date.valueOf(day),
                java.sql.Timestamp.from(s.scheduledAt)));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("membershipId", r.get("membershipId"));
            m.put("userId", r.get("userId"));
            m.put("fullName", r.get("fullName"));
            m.put("role", r.get("role"));
            Object status = r.get("attendanceStatus");
            m.put("attendance", status == null ? null : Map.of("status", status,
                    "version", r.get("attendanceVersion"), "recordedAt", r.get("recordedAt")));
            Object kind = r.get("apologyKind");
            Map<String, Object> apology = null;
            if (kind != null) {
                apology = new LinkedHashMap<>();
                apology.put("kind", kind);
                apology.put("reason", r.get("apologyReason"));
                apology.put("timely", r.get("apologyTimely"));
                apology.put("submittedAt", r.get("apologySubmittedAt"));
            }
            m.put("apology", apology);
            // Absent with no apology to the Chairperson and Secretary beforehand.
            boolean absent = status != null && !"PRESENT".equals(status);
            m.put("unnotifiedAbsence", absent && (apology == null || !Boolean.TRUE.equals(apology.get("timely"))));
            out.add(m);
        }
        return out;
    }
}
