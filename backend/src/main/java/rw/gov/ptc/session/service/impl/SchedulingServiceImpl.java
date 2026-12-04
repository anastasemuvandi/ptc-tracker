package rw.gov.ptc.session.service.impl;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.calendar.service.WorkingDayCalendar;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Enums;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.config.component.ConfigKeys;
import rw.gov.ptc.config.service.ConfigService;
import rw.gov.ptc.file.entity.ProcFile;
import rw.gov.ptc.file.repository.ProcFileRepository;
import rw.gov.ptc.request.dto.ScheduleRequest;
import rw.gov.ptc.request.service.RequestService;
import rw.gov.ptc.session.dto.AddItem;
import rw.gov.ptc.session.dto.PlannedItem;
import rw.gov.ptc.session.dto.PlannedRequest;
import rw.gov.ptc.session.dto.SeriesPlan;
import rw.gov.ptc.session.dto.SeriesRequest;
import rw.gov.ptc.session.dto.SeriesResult;
import rw.gov.ptc.session.dto.SessionRequest;
import rw.gov.ptc.security.Access;
import rw.gov.ptc.session.entity.CommitteeSession;
import rw.gov.ptc.session.enums.SessionKind;
import rw.gov.ptc.session.service.AgendaService;
import rw.gov.ptc.session.service.SchedulingService;
import rw.gov.ptc.session.service.SessionService;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class SchedulingServiceImpl implements SchedulingService {

    private final SessionService sessions;
    private final AgendaService agenda;
    private final RequestService requests;
    private final ProcFileRepository files;
    private final WorkingDayCalendar calendar;
    private final ConfigService config;
    private final AuditService audit;
    private final Access access;

    public SchedulingServiceImpl(SessionService sessions, AgendaService agenda, RequestService requests,
                                 ProcFileRepository files, WorkingDayCalendar calendar, ConfigService config,
                                 AuditService audit, Access access) {
        this.sessions = sessions;
        this.agenda = agenda;
        this.requests = requests;
        this.files = files;
        this.calendar = calendar;
        this.config = config;
        this.audit = audit;
        this.access = access;
    }

    @Override
    @Transactional
    public CommitteeSession schedule(SessionRequest req) {
        CommitteeSession s = sessions.create(req);
        for (PlannedItem item : req.items() == null ? List.<PlannedItem>of() : req.items()) {
            ProcFile f = files.findById(item.fileId()).orElseThrow(() -> ApiException.notFound("File"));
            agenda.add(s.id, new AddItem(f.id, f.itemType, null, null, item.activities()));
        }
        for (PlannedRequest r : req.requests() == null ? List.<PlannedRequest>of() : req.requests()) {
            requests.schedule(r.requestId(), new ScheduleRequest(s.id, null, r.activities()));
        }
        return s;
    }

    @Override
    @Transactional(readOnly = true)
    public SeriesPlan previewSeries(SeriesRequest req) {
        return plan(req);
    }

    @Override
    @Transactional
    public SeriesResult scheduleSeries(SeriesRequest req) {
        SeriesPlan plan = plan(req);
        List<CommitteeSession> created = new ArrayList<>();
        for (Instant at : plan.sessions()) {
            created.add(sessions.create(new SessionRequest(req.committeeId(), SessionKind.ORDINARY.name(), at,
                    req.location(), req.shortNoticeReason(), null, null, null)));
        }
        Map<String, Object> series = new LinkedHashMap<>();
        series.put("weekdays", req.weekdays());
        series.put("from", req.from().toString());
        series.put("to", req.to().toString());
        series.put("time", req.time().toString());
        series.put("location", req.location());
        series.put("sessionNumbers", created.stream().map(c -> c.sessionNumber).toList());
        series.put("skipped", plan.skipped().stream().map(LocalDate::toString).toList());
        series.put("taken", plan.taken().stream().map(LocalDate::toString).toList());
        audit.record("SCHEDULE_SERIES", "committee", req.committeeId(), null, series);
        return new SeriesResult(created, plan.skipped(), plan.taken());
    }

    /** Checks the request and lists the dates; holidays and other non-working days are skipped. */
    private SeriesPlan plan(SeriesRequest req) {
        if (req.committeeId() == null) {
            throw ApiException.badRequest("session.committee_required", "Choose the committee");
        }
        access.requireChairpersonOrSecretary(req.committeeId());
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (String d : req.weekdays() == null ? List.<String>of() : req.weekdays()) {
            DayOfWeek day = Enums.parse(DayOfWeek.class, d);
            if (day == null) {
                throw ApiException.badRequest("series.weekdays_required", "Choose the days of the week");
            }
            days.add(day);
        }
        if (days.isEmpty()) {
            throw ApiException.badRequest("series.weekdays_required", "Choose the days of the week");
        }
        if (req.from() == null || req.to() == null || req.time() == null) {
            throw ApiException.badRequest("series.invalid", "Choose the time and the first and last dates");
        }
        if (req.to().isBefore(req.from())) {
            throw ApiException.badRequest("series.invalid_range", "The last date must not be before the first");
        }
        if (req.from().isBefore(Time.today())) {
            throw ApiException.rule("series.past", "The series cannot start in the past");
        }
        int maxMonths = config.snapshot().getInt(ConfigKeys.SESSION_SERIES_MAX_MONTHS);
        if (req.to().isAfter(req.from().plusMonths(maxMonths).minusDays(1))) {
            throw ApiException.rule("series.too_long", "A series may cover at most " + maxMonths + " months",
                    Map.of("maxMonths", maxMonths));
        }
        Instant now = Instant.now();
        List<Instant> at = new ArrayList<>();
        List<LocalDate> skipped = new ArrayList<>();
        List<LocalDate> taken = new ArrayList<>();
        Set<LocalDate> busy = sessions.busyDays(req.committeeId(), req.from(), req.to());
        for (LocalDate d = req.from(); !d.isAfter(req.to()); d = d.plusDays(1)) {
            if (!days.contains(d.getDayOfWeek())) {
                continue;
            }
            Instant start = d.atTime(req.time()).atZone(Time.KIGALI).toInstant();
            if (!start.isAfter(now)) {
                continue;
            }
            if (busy.contains(d)) {
                taken.add(d);
            } else if (calendar.isWorkingDay(d)) {
                at.add(start);
            } else {
                skipped.add(d);
            }
        }
        if (at.isEmpty()) {
            throw ApiException.rule("series.empty", "No working day matches the chosen days in this range");
        }
        return new SeriesPlan(at, skipped, taken);
    }
}
