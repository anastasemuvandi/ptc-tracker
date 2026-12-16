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
import rw.gov.ptc.committee.dto.NewPeriod;
import rw.gov.ptc.committee.dto.Replacement;
import rw.gov.ptc.committee.dto.UpdateCommittee;
import rw.gov.ptc.committee.entity.Committee;
import rw.gov.ptc.committee.entity.CommitteePeriod;
import rw.gov.ptc.committee.entity.Membership;
import rw.gov.ptc.committee.entity.MembershipReplacement;
import rw.gov.ptc.committee.enums.CommitteeStatus;
import rw.gov.ptc.committee.enums.MembershipStatus;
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

import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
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
    private final CompositionRules rules;
    private final ConfigService config;
    private final AuditService audit;
    private final IdentityAdmin identity;
    private final Access access;
    private final JdbcTemplate jdbc;

    public CommitteeServiceImpl(CommitteeRepository committees, MembershipRepository memberships,
                            MembershipReplacementRepository replacements, CommitteePeriodRepository periods,
                            CompositionRules rules, ConfigService config, AuditService audit, IdentityAdmin identity,
                            Access access, JdbcTemplate jdbc) {
        this.committees = committees;
        this.memberships = memberships;
        this.replacements = replacements;
        this.periods = periods;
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

    @Override
    @Transactional
    public Committee create(CreateCommittee req) {
        access.requireCbm();
        if (blank(req.name()) || req.periodStart() == null) {
            throw ApiException.badRequest("committee.invalid", "Name and start date are required");
        }
        String name = cleanName(req.name());
        if (committees.existsByNameIgnoreCase(name)) {
            throw nameTaken(name);
        }
        Committee c = new Committee();
        c.name = name;
        c.code = uniqueCode(name);
        c.size = defaultSize(config.snapshot());
        c.createdBy = access.userId();
        save(c);
        audit.created("committee", c.id, c);
        openPeriod(c, req.periodStart(), null);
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
        if (!blank(req.name())) {
            String name = cleanName(req.name());
            if (committees.existsByNameIgnoreCaseAndIdNot(name, id)) {
                throw nameTaken(name);
            }
            c.name = name;
        }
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
        save(c);
        audit.updated("committee", c.id, before, c);
        return c;
    }

    private static String cleanName(String name) {
        return name.trim().replaceAll("\\s+", " ");
    }

    private static ApiException nameTaken(String name) {
        return new ApiException(org.springframework.http.HttpStatus.CONFLICT, "committee.name_taken",
                "A committee named \"" + name + "\" already exists", Map.of("name", name));
    }

    /** The unique index also catches a name taken by a concurrent request. */
    private void save(Committee c) {
        try {
            committees.saveAndFlush(c);
        } catch (DataIntegrityViolationException e) {
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("uq_committee_name")) {
                throw nameTaken(c.name);
            }
            throw e;
        }
    }

    /**
     * Short code used in session numbers (PTCA 2026/014), derived from the
     * name: the initials of three or more words, otherwise the words joined;
     * a number is appended when another committee of the institution has it.
     */
    private String uniqueCode(String name) {
        List<String> words = Arrays.stream(Normalizer.normalize(name, Normalizer.Form.NFD)
                        .replaceAll("\\p{M}", "").toUpperCase().split("[^A-Z0-9]+"))
                .filter(w -> !w.isEmpty()).toList();
        String base = words.size() >= 3
                ? String.join("", words.stream().map(w -> Character.isDigit(w.charAt(0)) ? w : w.substring(0, 1)).toList())
                : String.join("", words);
        base = base.isEmpty() ? "PTC" : base.substring(0, Math.min(base.length(), 10));
        Set<String> taken = new HashSet<>();
        committees.findAll().forEach(other -> taken.add(other.code));
        String code = base;
        for (int n = 2; taken.contains(code); n++) {
            code = base + n;
        }
        return code;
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

    @Override
    @Transactional
    public CommitteePeriod reappoint(UUID committeeId, NewPeriod req) {
        access.requireCbm();
        Committee c = get(committeeId);
        if (c.status != CommitteeStatus.ACTIVE) {
            throw ApiException.rule("committee.inactive", "The committee is dissolved");
        }
        if (req.startsOn() == null) {
            throw ApiException.badRequest("committee.period_start_required", "Choose the date the new period starts");
        }
        if (req.startsOn().isAfter(Time.today())) {
            throw ApiException.rule("committee.period_future", "Start the new period on or after its start date");
        }
        return openPeriod(c, req.startsOn(), req.appointmentRef());
    }

    /**
     * Each appointment of the committee opens a period; its end follows from
     * the configured period length. A period still running is closed the day
     * before the new one starts. Seats of the old period end, except the
     * Secretary's (the procurement officer is a permanent member), which
     * continues into the new period. Past members may be appointed again.
     */
    private CommitteePeriod openPeriod(Committee c, LocalDate start, String appointmentRef) {
        Optional<CommitteePeriod> current = currentPeriod(c.id);
        if (current.isPresent()) {
            CommitteePeriod p = current.get();
            if (!start.isAfter(p.startsOn)) {
                throw ApiException.rule("committee.period_overlap",
                        "A new period must start after the current one (" + p.startsOn + ")",
                        Map.of("currentStart", p.startsOn));
            }
            if (p.closedOn == null && !start.isAfter(p.endsOn)) {
                var before = audit.snapshot(p);
                p.closedOn = start.minusDays(1);
                periods.saveAndFlush(p);
                audit.updated("committee_period", p.id, before, p);
            }
        }
        CommitteePeriod p = new CommitteePeriod();
        p.committeeId = c.id;
        p.startsOn = start;
        p.endsOn = start.plusMonths(config.snapshot().getInt(ConfigKeys.COMMITTEE_PERIOD_MONTHS)).minusDays(1);
        p.appointmentRef = blank(appointmentRef) ? null : appointmentRef.trim();
        p.openedBy = access.userId();
        periods.saveAndFlush(p);
        audit.created("committee_period", p.id, p);
        for (Membership m : active(c.id)) {
            if ("SECRETARY".equals(m.role)) {
                endMembership(m, MembershipStatus.ENDED, "Continues into the committee period starting " + start, null);
                Membership next = newMembership(c, new Appointment(m.userId, m.role, start, m.appointmentRef, null));
                audit.record("APPOINT", "committee_membership", next.id, null, next);
                AfterCommit.run(() -> identity.membershipChanged(next.userId));
            } else {
                endMembership(m, MembershipStatus.ENDED, "Committee period ended", null);
            }
        }
        return p;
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
            List<Membership> previous = memberships.findByCommitteeIdAndUserIdOrderByTermEndDesc(committeeId, a.userId());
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
        m.consecutiveTerm = CompositionRules.consecutiveTerm(
                memberships.findByCommitteeIdAndUserIdOrderByTermEndDesc(c.id, a.userId()), start);
        m.appointmentRef = blank(a.appointmentRef()) ? null : a.appointmentRef().trim();
        m.appointedBy = access.userId();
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
     * The seat keeps its term and consecutive-term count; the composition rules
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
        if (blank(req.appointmentRef())) {
            throw ApiException.badRequest("committee.appointment_ref_required", "Give the appointment reference");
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
        m.appointmentRef = req.appointmentRef().trim();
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
        // Replacing every member is a new appointment of the committee
        // (unless its current period only started today).
        CommitteePeriod period = "ALL".equals(req.scope())
                && currentPeriod(committeeId).map(p -> p.startsOn.isBefore(Time.today())).orElse(true)
                ? openPeriod(c, Time.today(), null) : null;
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
        out.put("period", period);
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
                 WHERE m.status = 'ACTIVE' AND c.status = 'ACTIVE' AND c.id <> ?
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
