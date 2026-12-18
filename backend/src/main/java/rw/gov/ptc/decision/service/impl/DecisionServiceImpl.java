package rw.gov.ptc.decision.service.impl;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.auth.api.StepUpVerifier;
import rw.gov.ptc.auth.api.CommitteeRole;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Rows;
import rw.gov.ptc.config.component.ConfigKeys;
import rw.gov.ptc.config.dto.ConfigSnapshot;
import rw.gov.ptc.config.service.ConfigService;
import rw.gov.ptc.decision.dto.DraftRequest;
import rw.gov.ptc.decision.dto.Threshold;
import rw.gov.ptc.decision.dto.VoteRequest;
import rw.gov.ptc.decision.entity.Decision;
import rw.gov.ptc.decision.entity.Vote;
import rw.gov.ptc.decision.enums.DecisionStatus;
import rw.gov.ptc.decision.repository.DecisionRepository;
import rw.gov.ptc.decision.repository.VoteRepository;
import rw.gov.ptc.decision.service.DecisionService;
import rw.gov.ptc.decision.service.DeclarationService;
import rw.gov.ptc.file.component.FileStages;
import rw.gov.ptc.file.entity.ProcFile;
import rw.gov.ptc.file.repository.ProcFileRepository;
import rw.gov.ptc.security.Access;
import rw.gov.ptc.session.service.ActivityService;
import rw.gov.ptc.session.component.SessionAccess;
import rw.gov.ptc.session.dto.Quorum;
import rw.gov.ptc.session.entity.AgendaItem;
import rw.gov.ptc.session.entity.CommitteeSession;
import rw.gov.ptc.session.enums.AgendaItemStatus;
import rw.gov.ptc.session.enums.SessionStatus;
import rw.gov.ptc.session.repository.AgendaItemRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class DecisionServiceImpl implements DecisionService {

    private static final Set<String> CHOICES = Set.of("FOR", "AGAINST", "ABSTAIN");

    private final DecisionRepository decisions;
    private final VoteRepository votes;
    private final AgendaItemRepository items;
    private final ProcFileRepository files;
    private final FileStages stages;
    private final SessionAccess sessions;
    private final DeclarationService declarations;
    private final ConfigService config;
    private final StepUpVerifier stepUp;
    private final AuditService audit;
    private final Access access;
    private final JdbcTemplate jdbc;
    private final ActivityService activities;

    public DecisionServiceImpl(DecisionRepository decisions, VoteRepository votes, AgendaItemRepository items,
                           ProcFileRepository files, FileStages stages, SessionAccess sessions,
                           DeclarationService declarations, ConfigService config, StepUpVerifier stepUp,
                           AuditService audit, Access access, JdbcTemplate jdbc, ActivityService activities) {
        this.activities = activities;
        this.decisions = decisions;
        this.votes = votes;
        this.items = items;
        this.files = files;
        this.stages = stages;
        this.sessions = sessions;
        this.declarations = declarations;
        this.config = config;
        this.stepUp = stepUp;
        this.audit = audit;
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public Decision get(UUID id) {
        Decision d = decisions.findById(id).orElseThrow(() -> ApiException.notFound("Decision"));
        sessions.readable(d.sessionId);
        return d;
    }

    // ---------------------------------------------------------------- view

    @Override
    public Map<String, Object> forItem(UUID agendaItemId) {
        AgendaItem item = declarations.item(agendaItemId);
        CommitteeSession s = sessions.readable(item.sessionId);
        Decision d = decisions.findByAgendaItemId(item.id).orElse(null);
        UUID me = access.userId();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decision", d);
        // The Chairperson, Vice-Chairperson and Secretary see each vote and dissent reason; other members,
        // the CBM and other readers see only the tally on the decision (and members their own vote, as myVote).
        Optional<CommitteeRole> role = access.committeeRole(s.committeeId);
        boolean officer = role.filter(CommitteeRole::isOfficer).isPresent();
        List<Map<String, Object>> voteRows = d == null || !officer ? List.of() : Rows.camel(jdbc.queryForList("""
                SELECT v.id, v.user_id, u.full_name, v.choice, v.dissent_reason, v.cast_at
                  FROM vote v JOIN app_user u ON u.id = v.user_id WHERE v.decision_id = ? ORDER BY v.cast_at
                """, d.id));
        out.put("view", officer ? "FULL" : "SUMMARY");
        out.put("votes", voteRows);
        out.put("threshold", d != null && d.requiredVotes != null
                ? new Threshold(d.presentCount, d.presentCount - d.eligibleVoters, d.eligibleVoters, d.requiredVotes,
                config.fromStored(d.configSnapshot).getFraction(ConfigKeys.VOTING_RULE).toString())
                : threshold(s, item, d == null ? config.fromStored(s.configSnapshot) : config.fromStored(d.configSnapshot)));
        out.put("quorum", sessions.quorum(s));
        Vote mine = d == null ? null : votes.findByDecisionIdAndUserId(d.id, me).orElse(null);
        out.put("myVote", mine);
        out.put("canVote", d != null && d.status == DecisionStatus.VOTING && mine == null && eligibleVoter(s, item, me));
        // A file from a request goes back to the requester, not to the CBM.
        out.put("requestId", item.fileId == null ? null : jdbc.queryForList(
                "SELECT id FROM ptc_request WHERE file_id = ?", UUID.class, item.fileId).stream().findFirst().orElse(null));
        return out;
    }

    /** Live threshold from current attendance and declarations. */
    Threshold threshold(CommitteeSession s, AgendaItem item, ConfigSnapshot cfg) {
        Integer present = jdbc.queryForObject(
                "SELECT count(*) FROM attendance WHERE session_id = ? AND status = 'PRESENT'", Integer.class, s.id);
        Integer excluded = jdbc.queryForObject("""
                SELECT count(*) FROM coi_declaration d
                  JOIN attendance a ON a.session_id = d.session_id AND a.user_id = d.user_id AND a.status = 'PRESENT'
                 WHERE d.agenda_item_id = ? AND d.has_interest
                """, Integer.class, item.id);
        int p = present == null ? 0 : present;
        int x = excluded == null ? 0 : excluded;
        ConfigSnapshot.Fraction rule = cfg.getFraction(ConfigKeys.VOTING_RULE);
        return new Threshold(p, x, p - x, rule.ceilOf(p - x), rule.toString());
    }

    private boolean eligibleVoter(CommitteeSession s, AgendaItem item, UUID userId) {
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM attendance a
                 WHERE a.session_id = ? AND a.user_id = ? AND a.status = 'PRESENT'
                   AND NOT EXISTS (SELECT 1 FROM coi_declaration d
                                    WHERE d.agenda_item_id = ? AND d.user_id = a.user_id AND d.has_interest)
                """, Integer.class, s.id, userId, item.id);
        return n != null && n > 0;
    }

    // --------------------------------------------------------------- draft

    @Override
    @Transactional
    public Decision draft(UUID agendaItemId, DraftRequest req) {
        AgendaItem item = declarations.item(agendaItemId);
        CommitteeSession s = sessions.forActingChair(item.sessionId);
        SessionAccess.requireOpen(s);
        if ("I".equals(item.itemType) || item.fileId == null) {
            throw ApiException.rule("decision.not_applicable",
                    "Administrative items cannot carry a procurement recommendation");
        }
        if (decisions.findByAgendaItemId(item.id).isPresent()) {
            throw ApiException.conflict("decision.exists", "This item already has a decision");
        }
        ConfigSnapshot cfg = config.snapshot();
        Decision d = new Decision();
        d.sessionId = s.id;
        d.agendaItemId = item.id;
        d.fileId = item.fileId;
        d.itemType = item.itemType;
        d.configSnapshot = cfg.json();
        d.createdBy = access.userId();
        apply(d, req, cfg);
        decisions.saveAndFlush(d);
        audit.created("decision", d.id, d);
        ProcFile f = files.findById(item.fileId).orElseThrow();
        if (FileStages.SCHEDULED.equals(f.stage) || FileStages.RECEIVED.equals(f.stage)) {
            stages.move(f, FileStages.UNDER_REVIEW, "Under review in session " + s.sessionNumber);
        }
        return d;
    }

    @Override
    @Transactional
    public Decision update(UUID id, DraftRequest req) {
        Decision d = get(id);
        sessions.forActingChair(d.sessionId);
        if (d.status != DecisionStatus.DRAFT) {
            throw ApiException.rule("decision.not_draft", "Only a draft recommendation can be edited");
        }
        if (req.version() != null && !req.version().equals(d.version)) {
            throw ApiException.conflict("concurrent_modification", "Reload and try again");
        }
        var before = audit.snapshot(d);
        apply(d, req, config.fromStored(d.configSnapshot));
        decisions.saveAndFlush(d);
        audit.updated("decision", d.id, before, d);
        return d;
    }

    private void apply(Decision d, DraftRequest req, ConfigSnapshot cfg) {
        List<String> codes = new ArrayList<>();
        cfg.get(ConfigKeys.RECOMMENDATION_CODES).path(d.itemType).forEach(n -> codes.add(n.asText()));
        if (req.recommendationCode() == null || !codes.contains(req.recommendationCode())) {
            throw ApiException.badRequest("decision.invalid_code", "Choose one of the recommendations for this item type",
                    Map.of("allowed", codes));
        }
        if (req.recommendationText() == null || req.recommendationText().isBlank()) {
            throw ApiException.badRequest("decision.text_required", "State the recommendation and its grounds");
        }
        d.recommendationCode = req.recommendationCode();
        d.recommendationText = req.recommendationText().trim();
        d.recommendedBidderRef = req.recommendedBidderRef() == null || req.recommendedBidderRef().isBlank()
                ? null : req.recommendedBidderRef().trim();
        d.contractValue = req.contractValue();
        d.currency = req.currency() == null ? null : req.currency().toUpperCase();
        d.structuredOutcome = req.structuredOutcome();
        if ("A".equals(d.itemType) && "AWARD".equals(d.recommendationCode)
                && (d.recommendedBidderRef == null || d.contractValue == null || d.currency == null)) {
            throw ApiException.badRequest("decision.award_details_required",
                    "An award recommendation needs the bidder reference, contract value and currency");
        }
        if (d.contractValue != null && (d.currency == null || d.contractValue.signum() < 0)) {
            throw ApiException.badRequest("decision.invalid_value", "Give a non-negative value with its currency");
        }
        if ("D".equals(d.itemType)) {
            applyExtensionDate(d);
        }
    }

    /**
     * The committee accepts an extension with the new completion date it sets: by default the
     * requested date, after the current completion date and never later than the requested date.
     * A rejection carries no date. (GRANT_PARTIAL_EXTENSION is kept for earlier decisions.)
     */
    private void applyExtensionDate(Decision d) {
        ObjectNode outcome = d.structuredOutcome instanceof ObjectNode o ? o.deepCopy() : JsonNodeFactory.instance.objectNode();
        if (!"GRANT_EXTENSION".equals(d.recommendationCode) && !"GRANT_PARTIAL_EXTENSION".equals(d.recommendationCode)) {
            outcome.remove("approvedCompletionDate");
            d.structuredOutcome = outcome.isEmpty() ? null : outcome;
            return;
        }
        Map<String, Object> ext = jdbc.queryForList(
                "SELECT completion_date_before, requested_completion_date FROM extension_request WHERE file_id = ?", d.fileId)
                .stream().findFirst().orElseThrow(() -> ApiException.rule("decision.extension_not_recorded",
                        "Record the extension request before the recommendation"));
        LocalDate before = ((java.sql.Date) ext.get("completion_date_before")).toLocalDate();
        LocalDate requested = ((java.sql.Date) ext.get("requested_completion_date")).toLocalDate();
        LocalDate given = requested;
        String raw = outcome.path("approvedCompletionDate").asText("");
        if (!raw.isBlank()) {
            try {
                given = LocalDate.parse(raw);
            } catch (java.time.format.DateTimeParseException ex) {
                throw ApiException.badRequest("decision.extension_date_required", "Give the new completion date");
            }
        }
        if (!given.isAfter(before) || given.isAfter(requested)) {
            throw ApiException.rule("decision.extension_date_range",
                    "The new completion date is after the current completion date and not later than the requested date",
                    Map.of("completionDate", before, "requestedDate", requested));
        }
        outcome.put("approvedCompletionDate", given.toString());
        d.structuredOutcome = outcome;
    }

    // -------------------------------------------------------------- voting

    @Override
    @Transactional
    public Decision openVoting(UUID id) {
        Decision d = get(id);
        CommitteeSession s = sessions.forActingChair(d.sessionId);
        if (d.status != DecisionStatus.DRAFT) {
            throw ApiException.rule("decision.not_draft", "Voting has already been opened");
        }
        if (s.status != SessionStatus.IN_PROGRESS) {
            throw ApiException.rule("decision.session_not_in_progress", "Votes are taken while the session is in progress");
        }
        Quorum q = sessions.quorum(s);
        if (!q.met()) {
            throw ApiException.rule("decision.no_quorum", "Quorum is not met: " + q.needed() + " more member(s) needed",
                    Map.of("present", q.present(), "required", q.required(), "needed", q.needed()));
        }
        AgendaItem item = items.findById(d.agendaItemId).orElseThrow();
        // No interest is the default: only members who declared one are excluded from the vote.
        Threshold t = threshold(s, item, config.fromStored(d.configSnapshot));
        if (t.eligible() <= 0) {
            throw ApiException.rule("decision.no_eligible_voters", "No member present is eligible to vote on this file");
        }
        var before = audit.snapshot(d);
        d.presentCount = t.present();
        d.eligibleVoters = t.eligible();
        d.requiredVotes = t.required();
        d.status = DecisionStatus.VOTING;
        d.votingOpenedAt = Instant.now();
        d.votingClosesAt = d.votingOpenedAt.plus(java.time.Duration.ofMinutes(
                Math.max(1, config.snapshot().getInt(ConfigKeys.VOTING_PERIOD_MINUTES))));
        decisions.saveAndFlush(d);
        audit.record("OPEN_VOTING", "decision", d.id, before, d);
        return d;
    }

    @Override
    @Transactional
    public Vote vote(UUID id, VoteRequest req) {
        Decision d = get(id);
        CommitteeSession s = sessions.readable(d.sessionId);
        if (d.status != DecisionStatus.VOTING) {
            throw ApiException.rule("vote.not_open", "Voting is not open on this recommendation");
        }
        if (d.votingClosesAt != null && !Instant.now().isBefore(d.votingClosesAt)) {
            throw ApiException.rule("vote.period_over", "The voting period is over");
        }
        if (req.choice() == null || !CHOICES.contains(req.choice())) {
            throw ApiException.badRequest("vote.invalid_choice", "Vote for, against or abstain");
        }
        if (!"FOR".equals(req.choice()) && (req.dissentReason() == null || req.dissentReason().isBlank())) {
            throw ApiException.badRequest("vote.dissent_reason_required",
                    "Record your reasons: they appear in the minutes and protect you from joint liability");
        }
        UUID me = access.userId();
        access.requireMember(s.committeeId);
        AgendaItem item = items.findById(d.agendaItemId).orElseThrow();
        if (!eligibleVoter(s, item, me)) {
            throw ApiException.rule("vote.not_eligible",
                    "Only members present without a declared interest in this file may vote");
        }
        if (votes.findByDecisionIdAndUserId(d.id, me).isPresent()) {
            throw ApiException.conflict("vote.already_cast", "You have already voted on this recommendation");
        }
        var verifiedAt = stepUp.requireRecent(access.principal(), "VOTE");
        UUID membershipId = jdbc.queryForObject(
                "SELECT membership_id FROM attendance WHERE session_id = ? AND user_id = ?", UUID.class, s.id, me);
        Vote v = new Vote();
        v.decisionId = d.id;
        v.membershipId = membershipId;
        v.userId = me;
        v.choice = req.choice();
        v.dissentReason = "FOR".equals(req.choice()) ? null : req.dissentReason().trim();
        v.stepUpVerifiedAt = verifiedAt;
        votes.saveAndFlush(v);
        // Tally on the decision row under optimistic locking: concurrent votes
        // serialise through its version column.
        switch (v.choice) {
            case "FOR" -> d.votesFor++;
            case "AGAINST" -> d.votesAgainst++;
            default -> d.votesAbstained++;
        }
        decisions.saveAndFlush(d);
        audit.record("VOTE", "vote", v.id, null, v);
        // Every eligible member has voted: the vote closes without waiting for the end of the period.
        if (d.eligibleVoters != null && d.votesFor + d.votesAgainst + d.votesAbstained >= d.eligibleVoters) {
            close(d, "CLOSE_VOTING_ALL_VOTED");
        }
        return v;
    }

    @Override
    @Transactional
    public Decision closeVoting(UUID id) {
        Decision d = get(id);
        sessions.forActingChair(d.sessionId);
        if (d.status != DecisionStatus.VOTING) {
            throw ApiException.rule("vote.not_open", "Voting is not open on this recommendation");
        }
        // The vote runs for its period; it closes earlier only once everyone eligible has voted.
        boolean allVoted = d.eligibleVoters != null && d.votesFor + d.votesAgainst + d.votesAbstained >= d.eligibleVoters;
        if (!allVoted && d.votingClosesAt != null && Instant.now().isBefore(d.votingClosesAt)) {
            throw ApiException.rule("vote.period_running", "The vote closes at the end of its period",
                    Map.of("closesAt", d.votingClosesAt.toString()));
        }
        return close(d, "CLOSE_VOTING");
    }

    @Override
    @Transactional
    public int closeDue(Instant now) {
        List<Decision> due = decisions.findByStatusAndVotingClosesAtLessThanEqual(DecisionStatus.VOTING, now);
        for (Decision d : due) {
            close(d, "CLOSE_VOTING_AT_END");
        }
        // Everyone eligible has voted (for instance a vote opened before votes closed by themselves).
        List<Decision> complete = decisions.findVotingWithAllVotesCast();
        for (Decision d : complete) {
            close(d, "CLOSE_VOTING_ALL_VOTED");
        }
        return due.size() + complete.size();
    }

    @Override
    @Transactional
    public int closeOpenVotes(UUID sessionId) {
        int n = 0;
        for (Decision d : decisions.findBySessionId(sessionId)) {
            if (d.status == DecisionStatus.VOTING) {
                close(d, "CLOSE_VOTING_SESSION_ENDED");
                n++;
            }
        }
        return n;
    }

    /** Counts the votes cast; members who did not vote are not counted in favour. */
    private Decision close(Decision d, String action) {
        var before = audit.snapshot(d);
        List<Vote> cast = votes.findByDecisionId(d.id);
        d.votesFor = (int) cast.stream().filter(v -> "FOR".equals(v.choice)).count();
        d.votesAgainst = (int) cast.stream().filter(v -> "AGAINST".equals(v.choice)).count();
        d.votesAbstained = (int) cast.stream().filter(v -> "ABSTAIN".equals(v.choice)).count();
        d.status = d.votesFor >= d.requiredVotes ? DecisionStatus.ADOPTED : DecisionStatus.NOT_ADOPTED;
        d.votingClosedAt = Instant.now();
        decisions.saveAndFlush(d);
        audit.record(action, "decision", d.id, before, d);
        AgendaItem item = items.findById(d.agendaItemId).orElseThrow();
        item.status = AgendaItemStatus.DISCUSSED;
        items.saveAndFlush(item);
        activities.votingClosed(item.id, d.status == DecisionStatus.ADOPTED,
                "Recommendation not adopted: %d for, %d against, %d abstained; %d required of %d eligible"
                        .formatted(d.votesFor, d.votesAgainst, d.votesAbstained,
                                d.requiredVotes == null ? 0 : d.requiredVotes, d.eligibleVoters == null ? 0 : d.eligibleVoters));
        return d;
    }

    @Override
    @Transactional
    public Decision issue(UUID id) {
        Decision d = get(id);
        CommitteeSession s = sessions.readable(d.sessionId);
        access.requireActingChair(s.committeeId);
        if (d.status != DecisionStatus.ADOPTED) {
            throw ApiException.rule("decision.not_adopted", "Only an adopted recommendation can be issued");
        }
        requireBidderFaultReasoning(d);
        var verifiedAt = stepUp.requireRecent(access.principal(), "ISSUE_RECOMMENDATION");
        var before = audit.snapshot(d);
        d.status = DecisionStatus.ISSUED;
        d.issuedAt = Instant.now();
        d.issuedBy = access.userId();
        d.issuedStepUpAt = verifiedAt;
        decisions.saveAndFlush(d);
        audit.record("ISSUE_RECOMMENDATION", "decision", d.id, before, d);
        stages.move(files.findById(d.fileId).orElseThrow(), FileStages.RECOMMENDATION_ISSUED,
                "Recommendation issued in session " + s.sessionNumber);
        return d;
    }

    /**
     * Type D on the bidder's-fault ground: delay penalties may apply instead,
     * so granting an extension needs the committee's recorded reasoning.
     * The ground list is read from the decision's own configuration snapshot.
     */
    private void requireBidderFaultReasoning(Decision d) {
        if (!"D".equals(d.itemType) || d.recommendationCode == null || !d.recommendationCode.startsWith("GRANT_")) {
            return;
        }
        var rows = jdbc.queryForList("""
                SELECT ground_code, penalties_considered, bidder_fault_reasoning
                  FROM extension_request WHERE file_id = ?
                """, d.fileId);
        if (rows.isEmpty()) {
            throw ApiException.rule("decision.extension_request_missing",
                    "Record the extension request before recommending an extension");
        }
        var row = rows.get(0);
        boolean bidderFault = false;
        for (var g : config.fromStored(d.configSnapshot).get(rw.gov.ptc.config.component.ConfigKeys.EXTENSION_GROUNDS)) {
            if (g.path("code").asText().equals(row.get("ground_code"))) {
                bidderFault = g.path("bidderFault").asBoolean(false);
            }
        }
        Object reasoning = row.get("bidder_fault_reasoning");
        if (bidderFault && (!Boolean.TRUE.equals(row.get("penalties_considered"))
                || reasoning == null || reasoning.toString().isBlank())) {
            throw ApiException.rule("extension.blocker.bidder_fault_reasoning",
                    "The delay is the bidder's fault: record that penalties were considered and why an extension is still recommended");
        }
    }

    @Override
    @Transactional
    public Decision submitToCbm(UUID id) {
        Decision d = get(id);
        sessions.forActingChair(d.sessionId);
        if (d.status != DecisionStatus.ISSUED) {
            throw ApiException.rule("decision.not_issued", "Issue the recommendation first");
        }
        if (fromRequest(d.fileId)) {
            throw ApiException.rule("decision.answer_requester", "A file from a request is answered to the requester, not the CBM");
        }
        stages.move(files.findById(d.fileId).orElseThrow(), FileStages.SUBMITTED_TO_CBM, "Submitted to the CBM");
        audit.record("SUBMIT_TO_CBM", "decision", d.id, null, Map.of("fileId", d.fileId));
        return d;
    }

    private boolean fromRequest(UUID fileId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM ptc_request WHERE file_id = ?)", Boolean.class, fileId));
    }
}
