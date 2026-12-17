package rw.gov.ptc.committee.service.impl;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.auth.api.IdentityAdmin;
import rw.gov.ptc.committee.component.AfterCommit;
import rw.gov.ptc.committee.component.CompositionRules;
import rw.gov.ptc.committee.dto.AppointMany;
import rw.gov.ptc.committee.dto.Appointment;
import rw.gov.ptc.committee.dto.ChangeRole;
import rw.gov.ptc.committee.dto.CreateCommittee;
import rw.gov.ptc.committee.dto.Replacement;
import rw.gov.ptc.committee.dto.UpdateCommittee;
import rw.gov.ptc.committee.entity.Committee;
import rw.gov.ptc.committee.entity.CommitteeName;
import rw.gov.ptc.committee.entity.CommitteePeriod;
import rw.gov.ptc.committee.entity.Membership;
import rw.gov.ptc.committee.entity.MembershipReplacement;
import rw.gov.ptc.committee.enums.CommitteeStatus;
import rw.gov.ptc.committee.enums.MembershipStatus;
import rw.gov.ptc.committee.repository.CommitteeNameRepository;
import rw.gov.ptc.committee.repository.CommitteePeriodRepository;
import rw.gov.ptc.committee.repository.CommitteeRepository;
import rw.gov.ptc.committee.repository.MembershipReplacementRepository;
import rw.gov.ptc.committee.repository.MembershipRepository;
import rw.gov.ptc.committee.service.CommitteeService;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.config.component.ConfigKeys;
import rw.gov.ptc.config.dto.ConfigSnapshot;
import rw.gov.ptc.config.service.ConfigService;
import rw.gov.ptc.security.Access;
import rw.gov.ptc.tenancy.TenantContext;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class CommitteeServiceImpl implements CommitteeService {

    private static final Set<String> ROLES = Set.of("CHAIRPERSON", "VICE_CHAIRPERSON", "SECRETARY", "MEMBER");

    private final CommitteeRepository committees;
    private final MembershipRepository memberships;
    private final MembershipReplacementRepository replacements;
    private final CommitteePeriodRepository periods;
    private final CommitteeNameRepository names;
    private final CompositionRules rules;
    private final ConfigService config;
    private final AuditService audit;
    private final IdentityAdmin identity;
    private final Access access;
    private final JdbcTemplate jdbc;

    public CommitteeServiceImpl(CommitteeRepository committees, MembershipRepository memberships,
                            MembershipReplacementRepository replacements, CommitteePeriodRepository periods,
                            CommitteeNameRepository names, CompositionRules rules, ConfigService config, AuditService audit, IdentityAdmin identity,
                            Access access, JdbcTemplate jdbc) {
        this.committees = committees;
        this.memberships = memberships;
        this.replacements = replacements;
        this.periods = periods;
        this.names = names;
        this.rules = rules;
        this.config = config;
        this.audit = audit;
        this.identity = identity;
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public Committee get(UUID id) {
        return committees.findById(id).orElseThrow(() -> ApiException.notFound("Committee"));
    }

    // ------------------------------------------------------------ committees

    /**
     * The CBM picks a committee name and the start of the period. Committees of one
     * name never overlap: the new period must start after the latest one ends. The
     * new committee takes the size of the previous one of its name; if that one has
     * already ended, its Secretary, open files and pending requests come over now
     * (otherwise when it ends).
     */
    @Override
    @Transactional
    public Committee create(CreateCommittee req) {
        access.requireCbm();
        if (req.nameId() == null || req.periodStart() == null) {
            throw ApiException.badRequest("committee.invalid", "Choose the committee name and the start date");
        }
        // One creation per name at a time, so two cannot both pass the overlap check.
        if (jdbc.queryForList("SELECT id FROM committee_name WHERE id = ? FOR UPDATE", UUID.class, req.nameId()).isEmpty()) {
            throw ApiException.notFound("Committee name");
        }
        CommitteeName n = names.findById(req.nameId()).orElseThrow(() -> ApiException.notFound("Committee name"));
        Committee previous = null;
        LocalDate previousEnd = null;
        for (Committee other : committees.findByNameIdOrderByCreatedAtAsc(n.id)) {
            Optional<CommitteePeriod> p = currentPeriod(other.id);
            LocalDate end = p.map(x -> x.closedOn != null ? x.closedOn : x.endsOn).orElse(null);
            if (end != null && (previousEnd == null || end.isAfter(previousEnd))) {
                previous = other;
                previousEnd = end;
            }
        }
        if (previousEnd != null && !req.periodStart().isAfter(previousEnd)) {
            throw ApiException.rule("committee.period_overlap",
                    "\"" + n.name + "\" runs until " + previousEnd + "; the next committee of that name must start after it",
                    Map.of("name", n.name, "previousEnd", previousEnd, "earliestStart", previousEnd.plusDays(1)));
        }
        Committee c = new Committee();
        c.nameId = n.id;
        c.name = n.name;
        c.code = n.code;
        c.size = previous != null ? previous.size : defaultSize(config.snapshot());
        c.createdBy = access.userId();
        committees.saveAndFlush(c);
        audit.created("committee", c.id, c);
        openPeriod(c, req.periodStart(), null);
        if (previous != null && previous.status == CommitteeStatus.ENDED) {
            handOver(previous, c);
        }
        return c;
    }

    @Override
    @Transactional
    public Committee update(UUID id, UpdateCommittee req) {
        access.requireCbm();
        Committee c = get(id);
        if (req.version() != null && !req.version().equals(c.version)) {
            throw ApiException.conflict("concurrent_modification", "Reload and try again");
        }
        var before = audit.snapshot(c);
        if (req.size() != null && req.size() != c.size) {
            checkSize(req.size(), config.snapshot());
            int active = memberships.findByCommitteeIdAndStatusOrderByRoleAsc(id, MembershipStatus.ACTIVE).size();
            if (req.size() < active) {
                throw ApiException.rule("committee.size_below_members",
                        "End memberships before reducing the committee below its current " + active + " members",
                        Map.of("active", active));
            }
            c.size = req.size();
        }
        if (req.regulatorAuthRef() != null) c.regulatorAuthRef = req.regulatorAuthRef();
        if (req.regulatorAuthDate() != null) c.regulatorAuthDate = req.regulatorAuthDate();
        committees.saveAndFlush(c);
        audit.updated("committee", c.id, before, c);
        return c;
    }

    /** The committees created from the same name (its periods), this one included. */
    private List<UUID> lineage(Committee c) {
        return committees.findByNameIdOrderByCreatedAtAsc(c.nameId).stream().map(x -> x.id).toList();
    }

    /** A person's earlier seats on this committee and the earlier committees of its name, latest first. */
    private List<Membership> previousSeats(Committee c, UUID userId) {
        return memberships.findByCommitteeIdInAndUserIdOrderByTermEndDesc(lineage(c), userId);
    }

    /** New committees take the smallest standard size; the CBM does not choose it. */
    private static int defaultSize(ConfigSnapshot cfg) {
        List<Integer> allowed = new ArrayList<>();
        cfg.get(ConfigKeys.COMMITTEE_ALLOWED_SIZES).forEach(n -> allowed.add(n.asInt()));
        return allowed.stream().min(Integer::compare).orElse(cfg.getInt(ConfigKeys.COMMITTEE_MINIMUM_SIZE));
    }

    // --------------------------------------------------------------- periods

    @Override
    public Optional<CommitteePeriod> currentPeriod(UUID committeeId) {
        return periods.findFirstByCommitteeIdOrderByStartsOnDesc(committeeId);
    }

    @Override
    public List<CommitteePeriod> periods(UUID committeeId) {
        return periods.findByCommitteeIdOrderByStartsOnDesc(committeeId);
    }

    /** A committee has one period, opened when it is created; its end follows from the configured length. */
    private CommitteePeriod openPeriod(Committee c, LocalDate start, String appointmentRef) {
        CommitteePeriod p = new CommitteePeriod();
        p.committeeId = c.id;
        p.startsOn = start;
        p.endsOn = start.plusMonths(config.snapshot().getInt(ConfigKeys.COMMITTEE_PERIOD_MONTHS)).minusDays(1);
        p.appointmentRef = blank(appointmentRef) ? null : appointmentRef.trim();
        p.openedBy = access.userId();
        periods.saveAndFlush(p);
        audit.created("committee_period", p.id, p);
        return p;
    }

    static final String PERIOD_ENDED = "Committee period ended";

    @Override
    @Transactional
    public int endExpiredPeriods(LocalDate today) {
        int ended = 0;
        for (Committee c : committees.findByStatus(CommitteeStatus.ACTIVE)) {
            Optional<CommitteePeriod> p = currentPeriod(c.id);
            LocalDate end = p.map(x -> x.closedOn != null ? x.closedOn : x.endsOn).orElse(null);
            if (end == null || !end.isBefore(today)) {
                continue;
            }
            var before = audit.snapshot(c);
            for (Membership m : active(c.id)) {
                endMembership(m, MembershipStatus.ENDED, PERIOD_ENDED, null);
            }
            c.status = CommitteeStatus.ENDED;
            committees.saveAndFlush(c);
            audit.record("STATUS_CHANGE", "committee", c.id, before, c);
            ended++;
            // The next committee of the name, if already created, takes over.
            for (Committee next : committees.findByNameIdOrderByCreatedAtAsc(c.nameId)) {
                if (next.status == CommitteeStatus.ACTIVE
                        && currentPeriod(next.id).map(x -> x.startsOn.isAfter(end)).orElse(false)) {
                    handOver(c, next);
                    break;
                }
            }
        }
        return ended;
    }

    /**
     * The next committee of a name takes over from the one whose period ended: its
     * permanent Secretary (unless the new committee already has one or the person
     * sits elsewhere), its open files (recorded as reassignments) with their pending
     * table requests, and the requests addressed to it that are not settled.
     */
    private void handOver(Committee from, Committee to) {
        UUID actor = TenantContext.userOrNull();
        // The permanent Secretary continues.
        boolean hasSecretary = active(to.id).stream().anyMatch(m -> "SECRETARY".equals(m.role));
        List<Membership> secretaries = memberships.findByCommitteeIdAndRoleOrderByTermEndDesc(from.id, "SECRETARY");
        if (!hasSecretary && !secretaries.isEmpty()) {
            Membership last = secretaries.get(0);
            boolean seatedElsewhere = !memberships.findByUserIdAndStatus(last.userId, MembershipStatus.ACTIVE).isEmpty();
            if (!seatedElsewhere) {
                LocalDate start = currentPeriod(to.id).map(p -> p.startsOn).orElse(Time.today());
                if (start.isBefore(Time.today())) {
                    start = Time.today();
                }
                Membership next = newMembership(to, new Appointment(last.userId, "SECRETARY", start, last.appointmentRef, null));
                audit.record("APPOINT", "committee_membership", next.id, null, next);
                AfterCommit.run(() -> identity.membershipChanged(next.userId));
            }
        }
        // Open files continue with the next committee.
        String reason = "The period of " + from.name + " ended; the file continues with the next committee of that name";
        for (UUID fileId : jdbc.queryForList("SELECT id FROM proc_file WHERE committee_id = ? AND closed_at IS NULL",
                UUID.class, from.id)) {
            jdbc.update("""
                    INSERT INTO file_reassignment (id, institution_id, file_id, from_committee_id, to_committee_id, reason, performed_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, rw.gov.ptc.common.Ids.newId(), from.institutionId, fileId, from.id, to.id, reason, actor);
            jdbc.update("UPDATE proc_file SET committee_id = ?, version = version + 1 WHERE id = ?", to.id, fileId);
            jdbc.update("UPDATE table_request SET committee_id = ? WHERE file_id = ? AND committee_id = ? AND status = 'PENDING'",
                    to.id, fileId, from.id);
            audit.record("REASSIGN", "proc_file", fileId, Map.of("committeeId", from.id), Map.of("committeeId", to.id));
        }
        // Requests not yet settled, and those whose file moved, are now addressed to the next committee.
        for (UUID requestId : jdbc.queryForList("""
                SELECT id FROM ptc_request
                 WHERE committee_id = ?
                   AND (status IN ('DRAFT', 'SUBMITTED', 'RETURNED')
                        OR file_id IN (SELECT id FROM proc_file WHERE committee_id = ?))
                """, UUID.class, from.id, to.id)) {
            jdbc.update("UPDATE ptc_request SET committee_id = ?, version = version + 1 WHERE id = ?", to.id, requestId);
            audit.record("UPDATE", "ptc_request", requestId, Map.of("committeeId", from.id), Map.of("committeeId", to.id));
        }
    }

    private void checkSize(int size, ConfigSnapshot cfg) {
        List<Integer> allowed = new ArrayList<>();
        cfg.get(ConfigKeys.COMMITTEE_ALLOWED_SIZES).forEach(n -> allowed.add(n.asInt()));
        int minimum = cfg.getInt(ConfigKeys.COMMITTEE_MINIMUM_SIZE);
        int smallestStandard = allowed.stream().min(Integer::compare).orElse(minimum);
        boolean ok = allowed.contains(size) || (size >= minimum && size < smallestStandard);
        if (!ok) {
            throw ApiException.rule("committee.size_not_allowed",
                    "Committee size must be one of " + allowed + " (or at least " + minimum + " for small institutions)",
                    Map.of("allowed", allowed, "minimum", minimum));
        }
    }

    // ----------------------------------------------------------- composition

    @Override
    public List<Membership> active(UUID committeeId) {
        return memberships.findByCommitteeIdAndStatusOrderByRoleAsc(committeeId, MembershipStatus.ACTIVE);
    }

    @Override
    public CompositionRules.Result composition(UUID committeeId) {
        Committee c = get(committeeId);
        List<CompositionRules.Seat> seats = active(committeeId).stream()
                .map(m -> new CompositionRules.Seat(m.userId, m.role, m.consecutiveTerm, false)).toList();
        return rules.evaluate(c, seats, config.snapshot());
    }

    @Override
    public CompositionRules.Result simulate(UUID committeeId, Set<UUID> outgoing, List<Appointment> appointments) {
        Committee c = get(committeeId);
        List<CompositionRules.Seat> seats = new ArrayList<>();
        for (Membership m : active(committeeId)) {
            if (!outgoing.contains(m.id)) {
                seats.add(new CompositionRules.Seat(m.userId, m.role, m.consecutiveTerm, false));
            }
        }
        for (Appointment a : appointments) {
            validateAppointment(a);
            LocalDate start = a.termStart() != null ? a.termStart() : defaultTermStart(committeeId);
            List<Membership> previous = previousSeats(c, a.userId());
            seats.add(new CompositionRules.Seat(a.userId(), a.role(), CompositionRules.consecutiveTerm(previous, start), true));
        }
        return rules.evaluate(c, seats, config.snapshot());
    }

    /** The CBM cites the appointment letter or decision for every seat. */
    private static void requireReference(Appointment a) {
        if (blank(a.appointmentRef())) {
            throw ApiException.badRequest("committee.appointment_ref_required", "Give the appointment reference");
        }
    }

    private static void validateAppointment(Appointment a) {
        if (a.userId() == null || a.role() == null || !ROLES.contains(a.role())) {
            throw ApiException.badRequest("committee.invalid_appointment", "Choose a person and a valid role");
        }
    }

    @Override
    @Transactional
    public Map<String, Object> appoint(UUID committeeId, Appointment a) {
        access.requireCbm();
        Committee c = get(committeeId);
        if (c.status != CommitteeStatus.ACTIVE) {
            throw ApiException.rule("committee.inactive", "The committee is dissolved");
        }
        requireReference(a);
        Set<UUID> outgoing = a.renewMembershipId() == null ? Set.of() : Set.of(a.renewMembershipId());
        CompositionRules.Result result = simulate(committeeId, outgoing, List.of(a));
        result.throwIfBlocked();
        if (a.renewMembershipId() != null) {
            Membership old = membershipOf(committeeId, a.renewMembershipId());
            if (!old.userId.equals(a.userId())) {
                throw ApiException.badRequest("committee.invalid_renewal", "A renewal must be for the same person");
            }
            endMembership(old, MembershipStatus.ENDED, "Renewed for a further term", null);
        }
        Membership m = newMembership(c, a);
        audit.record("APPOINT", "committee_membership", m.id, null, m);
        AfterCommit.run(() -> identity.membershipChanged(a.userId()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("membership", m);
        out.put("warnings", result.warnings());
        return out;
    }

    @Override
    @Transactional
    public Map<String, Object> appointMany(UUID committeeId, AppointMany req) {
        access.requireCbm();
        Committee c = get(committeeId);
        if (c.status != CommitteeStatus.ACTIVE) {
            throw ApiException.rule("committee.inactive", "The committee is dissolved");
        }
        if (req.appointments() == null || req.appointments().isEmpty()) {
            throw ApiException.badRequest("committee.invalid_appointment", "Choose at least one person");
        }
        // One common start; each person brings a role and an appointment reference.
        List<Appointment> appointments = req.appointments().stream()
                .map(a -> new Appointment(a.userId(), a.role(), req.termStart(), a.appointmentRef(), null)).toList();
        appointments.forEach(CommitteeServiceImpl::requireReference);
        CompositionRules.Result result = simulate(committeeId, Set.of(), appointments);
        result.throwIfBlocked();
        List<Membership> appointed = new ArrayList<>();
        for (Appointment a : appointments) {
            Membership m = newMembership(c, a);
            audit.record("APPOINT", "committee_membership", m.id, null, m);
            AfterCommit.run(() -> identity.membershipChanged(a.userId()));
            appointed.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("appointed", appointed);
        out.put("warnings", result.warnings());
        return out;
    }

    private Membership newMembership(Committee c, Appointment a) {
        ConfigSnapshot cfg = config.snapshot();
        LocalDate start = a.termStart() != null ? a.termStart() : defaultTermStart(c.id);
        LocalDate end = termEnd(c.id, start, cfg);
        Membership m = new Membership();
        m.committeeId = c.id;
        m.userId = a.userId();
        m.role = a.role();
        m.termStart = start;
        m.termEnd = end;
        // Consecutive terms count across the committees of the same name (Article 5).
        m.consecutiveTerm = CompositionRules.consecutiveTerm(previousSeats(c, a.userId()), start);
        m.appointmentRef = blank(a.appointmentRef()) ? null : a.appointmentRef().trim();
        m.appointedBy = TenantContext.userOrNull();
        memberships.saveAndFlush(m);
        return m;
    }

    /** Today, or the scheduled start of a committee period that has not begun yet. */
    private LocalDate defaultTermStart(UUID committeeId) {
        LocalDate today = Time.today();
        return currentPeriod(committeeId).map(p -> p.startsOn).filter(s -> s.isAfter(today)).orElse(today);
    }

    /**
     * A seat ends with the committee period: its start must fall within the
     * open period, and its end is the period's end. A committee without an
     * open period (legacy data) falls back to the configured term length.
     */
    private LocalDate termEnd(UUID committeeId, LocalDate start, ConfigSnapshot cfg) {
        Optional<CommitteePeriod> open = currentPeriod(committeeId).filter(p -> p.closedOn == null);
        if (open.isEmpty()) {
            return start.plusMonths(cfg.getInt(ConfigKeys.TERM_LENGTH_MONTHS)).minusDays(1);
        }
        CommitteePeriod p = open.get();
        if (start.isBefore(p.startsOn) || start.isAfter(p.endsOn)) {
            throw ApiException.rule("committee.term_outside_period",
                    "The term must start within the committee period (" + p.startsOn + " to " + p.endsOn + ")",
                    Map.of("from", p.startsOn, "to", p.endsOn));
        }
        return p.endsOn;
    }

    /**
     * Gives an active seat another role (e.g. a member designated Chairperson).
     * The seat keeps its term, consecutive-term count and appointment reference; the composition rules
     * still apply, so a role another member already holds is refused.
     */
    @Override
    @Transactional
    public Map<String, Object> changeRole(UUID committeeId, UUID membershipId, ChangeRole req) {
        access.requireCbm();
        Committee c = get(committeeId);
        if (c.status != CommitteeStatus.ACTIVE) {
            throw ApiException.rule("committee.inactive", "The committee is dissolved");
        }
        if (req == null || req.role() == null || !ROLES.contains(req.role())) {
            throw ApiException.badRequest("committee.invalid_appointment", "Choose a person and a valid role");
        }
        Membership m = membershipOf(committeeId, membershipId);
        if (m.status != MembershipStatus.ACTIVE) {
            throw ApiException.conflict("committee.membership_not_active", "This membership has already ended");
        }
        if (req.role().equals(m.role)) {
            throw ApiException.badRequest("committee.role_unchanged", "This member already holds that role");
        }
        List<CompositionRules.Seat> seats = active(committeeId).stream()
                .map(s -> new CompositionRules.Seat(s.userId, s.id.equals(m.id) ? req.role() : s.role, s.consecutiveTerm, false))
                .toList();
        CompositionRules.Result result = rules.evaluate(c, seats, config.snapshot());
        result.throwIfBlocked();
        var before = audit.snapshot(m);
        m.role = req.role();
        memberships.saveAndFlush(m);
        audit.record("CHANGE_ROLE", "committee_membership", m.id, before, m);
        UUID user = m.userId;
        AfterCommit.run(() -> identity.membershipChanged(user));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("membership", m);
        out.put("warnings", result.warnings());
        return out;
    }

    @Override
    @Transactional
    public Membership end(UUID committeeId, UUID membershipId, String reason) {
        access.requireCbm();
        if (blank(reason)) {
            throw ApiException.badRequest("committee.reason_required", "Give the reason for ending this membership");
        }
        Membership m = membershipOf(committeeId, membershipId);
        endMembership(m, MembershipStatus.ENDED, reason, null);
        return m;
    }

    private void endMembership(Membership m, MembershipStatus status, String reason, UUID replacementId) {
        if (m.status != MembershipStatus.ACTIVE) {
            throw ApiException.conflict("committee.membership_not_active", "This membership has already ended");
        }
        var before = audit.snapshot(m);
        m.status = status;
        m.endedAt = Instant.now();
        m.endReason = reason;
        m.replacementId = replacementId;
        memberships.saveAndFlush(m);
        audit.record("REPLACED".equals(status) ? "REPLACE" : "END_MEMBERSHIP", "committee_membership", m.id, before, m);
        UUID user = m.userId;
        AfterCommit.run(() -> identity.membershipChanged(user));
    }

    private Membership membershipOf(UUID committeeId, UUID membershipId) {
        Membership m = memberships.findById(membershipId).orElseThrow(() -> ApiException.notFound("Membership"));
        if (!m.committeeId.equals(committeeId)) {
            throw ApiException.notFound("Membership");
        }
        return m;
    }

    @Override
    @Transactional
    public Map<String, Object> replace(UUID committeeId, Replacement req) {
        access.requireCbm();
        Committee c = get(committeeId);
        if (blank(req.reason()) || req.reason().trim().length() < 10) {
            throw ApiException.badRequest("committee.replacement_reason_required",
                    "Replacement requires sound reasons: describe them (at least 10 characters)");
        }
        List<Membership> active = active(committeeId);
        Set<UUID> outgoing;
        if ("ALL".equals(req.scope())) {
            // Every member except the Secretary, who is permanent.
            outgoing = new HashSet<>(active.stream().filter(m -> !"SECRETARY".equals(m.role)).map(m -> m.id).toList());
        } else if ("SINGLE".equals(req.scope())) {
            if (req.outgoingMembershipIds() == null || req.outgoingMembershipIds().size() != 1) {
                throw ApiException.badRequest("committee.replacement_single", "Choose the one member being replaced");
            }
            outgoing = Set.of(req.outgoingMembershipIds().get(0));
            membershipOf(committeeId, req.outgoingMembershipIds().get(0));
        } else {
            throw ApiException.badRequest("committee.replacement_scope", "Scope must be SINGLE or ALL");
        }
        List<Appointment> appointments = req.appointments() == null ? List.of() : req.appointments();
        appointments.forEach(CommitteeServiceImpl::requireReference);
        CompositionRules.Result result = simulate(committeeId, outgoing, appointments);
        result.throwIfBlocked();

        MembershipReplacement r = new MembershipReplacement();
        r.committeeId = committeeId;
        r.scope = req.scope();
        r.reason = req.reason().trim();
        r.performedBy = access.userId();
        replacements.saveAndFlush(r);
        for (Membership m : active) {
            if (outgoing.contains(m.id)) {
                endMembership(m, MembershipStatus.REPLACED, r.reason, r.id);
            }
        }
        // The committee keeps its period: a new period is a new committee of the same name.
        List<Membership> appointed = new ArrayList<>();
        for (Appointment a : appointments) {
            Membership m = newMembership(c, a);
            audit.record("APPOINT", "committee_membership", m.id, null, m);
            AfterCommit.run(() -> identity.membershipChanged(a.userId()));
            appointed.add(m);
        }
        audit.record("REPLACE_MEMBERS", "membership_replacement", r.id, null, r);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("replacement", r);
        out.put("appointed", appointed);
        out.put("warnings", result.warnings());
        return out;
    }

    @Override
    public List<MembershipReplacement> replacements(UUID committeeId) {
        return replacements.findByCommitteeIdOrderByPerformedAtDesc(committeeId);
    }

    // ------------------------------------------------------------------ views

    @Override
    public List<Map<String, Object>> members(UUID committeeId) {
        return rw.gov.ptc.common.Rows.camel(jdbc.queryForList("""
                SELECT m.id AS membership_id, m.user_id, u.full_name, u.email, m.role, m.term_start, m.term_end,
                       m.consecutive_term, m.status, u.is_procurement_officer, m.appointment_ref, m.version
                  FROM committee_membership m JOIN app_user u ON u.id = m.user_id
                 WHERE m.committee_id = ? AND m.status = 'ACTIVE'
                 ORDER BY CASE m.role WHEN 'CHAIRPERSON' THEN 1 WHEN 'VICE_CHAIRPERSON' THEN 2
                                      WHEN 'SECRETARY' THEN 3 ELSE 4 END, u.full_name
                """, committeeId));
    }

    @Override
    public List<Map<String, Object>> candidates(UUID committeeId) {
        Committee c = get(committeeId);
        Set<String> excluded = new HashSet<>(config.snapshot().getStrings(ConfigKeys.EXCLUDED_OFFICES));
        Set<UUID> current = new HashSet<>(active(committeeId).stream().map(m -> m.userId).toList());
        // Seats held on other active committees: a person sits on a limited number (one by default).
        ConfigSnapshot cfg = config.snapshot();
        Integer maxSeats = cfg.has(ConfigKeys.MAX_SEATS_PER_PERSON) ? cfg.getInt(ConfigKeys.MAX_SEATS_PER_PERSON) : null;
        Map<UUID, List<String>> seatsElsewhere = new HashMap<>();
        jdbc.query("""
                SELECT DISTINCT m.user_id, c.name
                  FROM committee_membership m JOIN committee c ON c.id = m.committee_id
                 WHERE m.status = 'ACTIVE' AND c.status = 'ACTIVE'
                   AND c.name_id <> (SELECT name_id FROM committee WHERE id = ?)
                 ORDER BY c.name
                """, rs -> {
            seatsElsewhere.computeIfAbsent(rs.getObject("user_id", UUID.class), k -> new ArrayList<>()).add(rs.getString("name"));
        }, committeeId);
        List<Map<String, Object>> out = new ArrayList<>();
        jdbc.query("""
                SELECT u.id, u.full_name, u.email, u.job_title, u.office_holder_code, u.is_procurement_officer, u.status,
                       EXISTS (SELECT 1 FROM user_role r WHERE r.user_id = u.id AND r.role = 'CBM') AS cbm,
                       (EXISTS (SELECT 1 FROM user_role r WHERE r.user_id = u.id AND r.role = 'REQUESTER')
                        AND NOT EXISTS (SELECT 1 FROM user_role r WHERE r.user_id = u.id AND r.role <> 'REQUESTER')) AS project_staff
                  FROM app_user u WHERE u.status IN ('ACTIVE', 'INVITED') AND u.institution_id IS NOT NULL
                 ORDER BY u.full_name
                """, rs -> {
            UUID id = rs.getObject("id", UUID.class);
            String office = rs.getString("office_holder_code");
            String reason = null;
            if (rs.getBoolean("cbm") || "CBM".equals(office)) {
                reason = "composition.cbm_cannot_be_member";
            } else if (rs.getBoolean("project_staff")) {
                reason = "composition.project_staff";
            } else if (office != null && excluded.contains(office)) {
                reason = "composition.excluded_office";
            } else if (current.contains(id)) {
                reason = "composition.already_member";
            } else if (maxSeats != null && seatsElsewhere.getOrDefault(id, List.of()).size() >= maxSeats) {
                reason = "composition.seat_limit";
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("userId", id);
            row.put("fullName", rs.getString("full_name"));
            row.put("email", rs.getString("email"));
            row.put("jobTitle", rs.getString("job_title"));
            row.put("officeHolderCode", office);
            row.put("isProcurementOfficer", rs.getBoolean("is_procurement_officer"));
            row.put("status", rs.getString("status"));
            row.put("otherCommittees", seatsElsewhere.getOrDefault(id, List.of()));
            row.put("eligible", reason == null);
            row.put("ineligibleReason", reason);
            out.add(row);
        });
        return out;
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
