package rw.gov.ptc.request.service.impl;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Enums;
import rw.gov.ptc.common.Rows;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.common.Uploads;
import rw.gov.ptc.config.component.ConfigKeys;
import rw.gov.ptc.config.dto.ConfigSnapshot;
import rw.gov.ptc.config.service.ConfigService;
import rw.gov.ptc.contractchange.service.ContractChangeService;
import rw.gov.ptc.evaluation.component.FileAccess;
import rw.gov.ptc.file.component.FileStages;
import rw.gov.ptc.file.component.Numbering;
import rw.gov.ptc.file.dto.FileRequest;
import rw.gov.ptc.file.entity.ProcFile;
import rw.gov.ptc.file.repository.ProcFileRepository;
import rw.gov.ptc.file.service.FileService;
import rw.gov.ptc.institution.entity.AppUser;
import rw.gov.ptc.institution.repository.AppUserRepository;
import rw.gov.ptc.institution.service.RequesterAccessService;
import rw.gov.ptc.notification.service.NotificationService;
import rw.gov.ptc.request.component.DocumentSignatures;
import rw.gov.ptc.request.dto.AcceptRequest;
import rw.gov.ptc.request.dto.MessageInput;
import rw.gov.ptc.request.dto.RequestInput;
import rw.gov.ptc.request.dto.ScheduleRequest;
import rw.gov.ptc.request.entity.PtcRequest;
import rw.gov.ptc.request.entity.RequestMessage;
import rw.gov.ptc.request.entity.RequestDocument;
import rw.gov.ptc.request.entity.RequestMinutes;
import rw.gov.ptc.request.enums.RequestMessageKind;
import rw.gov.ptc.request.enums.RequestStatus;
import rw.gov.ptc.request.repository.PtcRequestRepository;
import rw.gov.ptc.request.repository.RequestDocumentRepository;
import rw.gov.ptc.request.repository.RequestMinutesRepository;
import rw.gov.ptc.minutes.dto.Download;
import rw.gov.ptc.minutes.dto.RecommendationAddressee;
import rw.gov.ptc.minutes.service.RecommendationMinutesService;
import rw.gov.ptc.request.repository.RequestMessageRepository;
import rw.gov.ptc.request.service.RequestService;
import rw.gov.ptc.security.Access;
import rw.gov.ptc.session.dto.AddItem;
import rw.gov.ptc.session.service.AgendaService;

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
public class RequestServiceImpl implements RequestService {

    /** Request types that may concern a signed contract (amendment, extension). */
    private static final Set<String> NEEDS_CONTRACT = Set.of("C", "D");
    private static final String OTHER_GROUND = "OTHER";
    private static final int OTHER_GROUND_MAX = 200;
    private static final Set<RequestStatus> EDITABLE = Set.of(RequestStatus.DRAFT, RequestStatus.RETURNED);

    private final PtcRequestRepository requests;
    private final RequestDocumentRepository documents;
    private final AppUserRepository users;
    private final FileService files;
    private final FileAccess fileAccess;
    private final Numbering numbering;
    private final ConfigService config;
    private final NotificationService notifications;
    private final AuditService audit;
    private final Access access;
    private final JdbcTemplate jdbc;
    private final AgendaService agenda;
    private final RequestMessageRepository messages;
    private final ProcFileRepository procFiles;
    private final FileStages stages;
    private final RequesterAccessService consultants;
    private final ContractChangeService contractChanges;
    private final RequestMinutesRepository signedMinutes;
    private final RecommendationMinutesService recommendationMinutes;

    public RequestServiceImpl(PtcRequestRepository requests, RequestDocumentRepository documents, AppUserRepository users,
                              FileService files, FileAccess fileAccess, Numbering numbering, ConfigService config,
                              NotificationService notifications, AuditService audit, Access access, JdbcTemplate jdbc,
                              AgendaService agenda, RequestMessageRepository messages, ProcFileRepository procFiles,
                              FileStages stages, RequesterAccessService consultants, ContractChangeService contractChanges,
                              RequestMinutesRepository signedMinutes, RecommendationMinutesService recommendationMinutes) {
        this.signedMinutes = signedMinutes;
        this.recommendationMinutes = recommendationMinutes;
        this.consultants = consultants;
        this.contractChanges = contractChanges;
        this.agenda = agenda;
        this.messages = messages;
        this.procFiles = procFiles;
        this.stages = stages;
        this.requests = requests;
        this.documents = documents;
        this.users = users;
        this.files = files;
        this.fileAccess = fileAccess;
        this.numbering = numbering;
        this.config = config;
        this.notifications = notifications;
        this.audit = audit;
        this.access = access;
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- access

    /** A requester within their access period: started, and not ended. */
    private AppUser requireRequester() {
        return consultants.requireActiveConsultant();
    }

    private boolean canReview() {
        return access.isOfficerAnywhere() || access.canReadAllCommittees();
    }

    /**
     * Whether a reviewer deals with requests addressed to this committee: the CBM and
     * read-all roles see every committee's, officers their own committee's (and the
     * few older requests that name no committee).
     */
    private boolean concernsMe(UUID committeeId) {
        return committeeId == null || access.canReadAllCommittees() || access.committeeRole(committeeId).isPresent();
    }

    /** SQL filter matching {@link #concernsMe}: the committees the signed-in officer sits on. */
    private String inboxScope() {
        if (access.canReadAllCommittees()) {
            return "";
        }
        String ids = access.principal().committees().stream().map(g -> "'" + g.committeeId() + "'")
                .reduce((a, b) -> a + "," + b).orElse("NULL");
        return " AND (r.committee_id IS NULL OR r.committee_id IN (" + ids + "))";
    }

    private void requireOfficerAnywhere() {
        if (!access.isOfficerAnywhere()) {
            throw ApiException.forbidden("committee.officer_required",
                    "Only the Chairperson, Vice-Chairperson or Secretary may do this");
        }
    }

    private PtcRequest own(UUID id) {
        requireRequester();
        return requests.findById(id).filter(r -> r.requesterId.equals(access.userId()))
                .orElseThrow(() -> ApiException.notFound("Request"));
    }

    private PtcRequest editable(UUID id) {
        PtcRequest r = own(id);
        if (!EDITABLE.contains(r.status)) {
            throw ApiException.rule("request.not_editable", "Only a draft or returned request can be changed");
        }
        return r;
    }

    /** The requester, or a reviewer once the request is submitted. */
    private PtcRequest readable(UUID id) {
        PtcRequest r = requests.findById(id).orElseThrow(() -> ApiException.notFound("Request"));
        boolean mine = r.requesterId.equals(access.userId());
        if (!mine && !(canReview() && r.status != RequestStatus.DRAFT && concernsMe(r.committeeId))) {
            throw ApiException.notFound("Request");
        }
        return r;
    }

    // ----------------------------------------------------------------- views

    private static final String LIST_SQL = """
            SELECT r.id, r.request_number, r.item_type, r.title, r.status, r.contract_ref, r.contract_id, r.tender_ref,
                   r.submitted_at, r.decided_at, r.created_at, u.full_name AS requester_name,
                   r.committee_id, c.code AS committee_code, c.name AS committee_name,
                   (SELECT count(*) FROM request_document d WHERE d.request_id = r.id) AS document_count,
                   p.file_number, p.stage AS file_stage,
                   (SELECT m.kind FROM request_message m WHERE m.request_id = r.id
                     ORDER BY m.created_at DESC, m.id DESC LIMIT 1) AS last_message_kind,
                   (SELECT s.session_number FROM agenda_item a JOIN committee_session s ON s.id = a.session_id
                     WHERE a.file_id = r.file_id AND s.status IN ('PLANNED', 'IN_PROGRESS')
                     ORDER BY s.scheduled_at LIMIT 1) AS next_session_number,
                   (SELECT min(s.scheduled_at) FROM agenda_item a JOIN committee_session s ON s.id = a.session_id
                     WHERE a.file_id = r.file_id AND s.status IN ('PLANNED', 'IN_PROGRESS')) AS next_session_at
              FROM ptc_request r
              JOIN app_user u ON u.id = r.requester_id
              LEFT JOIN committee c ON c.id = r.committee_id
              LEFT JOIN proc_file p ON p.id = r.file_id
            """;

    @Override
    public List<Map<String, Object>> mine() {
        requireRequester();
        return Rows.camel(jdbc.queryForList(LIST_SQL + " WHERE r.requester_id = ? ORDER BY r.created_at DESC",
                access.userId()));
    }

    @Override
    public List<Map<String, Object>> inbox(String status) {
        if (!canReview()) {
            throw ApiException.forbidden("forbidden", "You are not allowed to do this");
        }
        RequestStatus wanted = Enums.parse(RequestStatus.class, status);
        if (status != null && (wanted == null || wanted == RequestStatus.DRAFT)) {
            return List.of();
        }
        if (wanted == null) {
            return Rows.camel(jdbc.queryForList(LIST_SQL + " WHERE r.status <> 'DRAFT'" + inboxScope()
                    + " ORDER BY (r.status = 'SUBMITTED') DESC, r.submitted_at DESC"));
        }
        return Rows.camel(jdbc.queryForList(LIST_SQL + " WHERE r.status = ?" + inboxScope() + " ORDER BY r.submitted_at DESC",
                wanted.name()));
    }

    @Override
    public Map<String, Object> detail(UUID id) {
        PtcRequest r = readable(id);
        Map<String, Object> out = new LinkedHashMap<>(Rows.camel(jdbc.queryForMap("""
                SELECT r.id, r.request_number, r.item_type, r.title, r.description, r.contract_ref, r.contract_id, r.tender_ref,
                       r.requested_completion_date, r.extension_ground, r.extension_ground_other, ct.current_completion_date AS contract_completion_date,
                       r.status, r.declared_at, r.submitted_at, r.decided_at, r.decision_note, r.created_at, r.version,
                       u.full_name AS requester_name, u.email AS requester_email, u.job_title AS requester_job_title,
                       d.full_name AS decided_by_name,
                       r.committee_id, c.code AS committee_code, c.name AS committee_name
                  FROM ptc_request r
                  JOIN app_user u ON u.id = r.requester_id
                  LEFT JOIN app_user d ON d.id = r.decided_by
                  LEFT JOIN committee c ON c.id = r.committee_id
                  LEFT JOIN contract ct ON ct.id = r.contract_id
                 WHERE r.id = ?
                """, id)));
        out.put("mine", r.requesterId.equals(access.userId()));
        out.put("documentsRequired", documentsRequired(r.itemType));
        out.put("documents", documentRows(id));
        out.put("file", fileProgress(r));
        out.put("messages", messageRows(id));
        out.put("exchange", exchange(r));
        return out;
    }

    private List<Map<String, Object>> messageRows(UUID requestId) {
        return Rows.camel(jdbc.queryForList("""
                SELECT m.id, m.kind, m.message, m.created_at, u.full_name AS author_name,
                       (m.author_id = r.requester_id) AS from_requester, m.decision_id
                  FROM request_message m JOIN app_user u ON u.id = m.author_id
                  JOIN ptc_request r ON r.id = m.request_id
                 WHERE m.request_id = ? ORDER BY m.created_at, m.id
                """, requestId)).stream().map(row -> {
            Object decisionId = row.remove("decisionId");
            if (row.get("kind").equals(RequestMessageKind.DECISION.name()) && decisionId != null) {
                row.put("decision", decisionSummary(UUID.fromString(decisionId.toString())));
                row.put("minutes", jdbc.queryForList("""
                        SELECT id, file_name, size_bytes, uploaded_at, source FROM request_minutes WHERE message_id = ?
                        """, UUID.fromString(row.get("id").toString())).stream().map(Rows::camel).findFirst().orElse(null));
            }
            return row;
        }).toList();
    }

    /**
     * Whose turn it is: COMMITTEE (reviewing; officers may ask or, once a
     * recommendation is issued, send the outcome), REQUESTER_REPLY (answer
     * the committee's ask), REQUESTER_DECISION (accept the outcome or ask
     * about it), OFFICER_ANSWER (answer the requester's question), DONE.
     */
    private Map<String, Object> exchange(PtcRequest r) {
        if (r.fileId == null) {
            return null;
        }
        RequestMessage last = messages.findFirstByRequestIdOrderByCreatedAtDescIdDesc(r.id).orElse(null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("state", turn(r, last));
        out.put("lastKind", last == null ? null : last.kind);
        out.put("openAskId", last != null && RequestMessageKind.ASKS.contains(last.kind) ? last.id : null);
        Optional<UUID> issued = issuedDecision(r.fileId);
        out.put("recommendationIssued", issued.isPresent());
        out.put("issuedDecision", issued.map(this::decisionSummary).orElse(null));
        // The signed minutes attached for the decision, not yet sent (reviewers only).
        boolean reviewer = !r.requesterId.equals(access.userId());
        // Whether the system can generate the minutes of recommendation for this kind of item.
        out.put("canGenerateMinutes", reviewer && issued.isPresent()
                && recommendationMinutes.kindFor(r.itemType).isPresent());
        out.put("pendingMinutes", !reviewer || issued.isEmpty() ? null : jdbc.queryForList("""
                SELECT m.id, m.file_name, m.size_bytes, m.uploaded_at, u.full_name AS uploaded_by_name, m.source
                  FROM request_minutes m JOIN app_user u ON u.id = m.uploaded_by
                 WHERE m.request_id = ? AND m.message_id IS NULL AND m.decision_id = ?
                """, r.id, issued.get()).stream().map(Rows::camel).findFirst().orElse(null));
        return out;
    }

    private String turn(PtcRequest r, RequestMessage last) {
        String stage = procFiles.findById(r.fileId).map(f -> f.stage).orElse(null);
        if (last != null && last.kind == RequestMessageKind.ACCEPTED || FileStages.CLOSED.equals(stage)) {
            return "DONE";
        }
        if (last == null || last.kind == RequestMessageKind.REPLY) {
            return "COMMITTEE";
        }
        if (RequestMessageKind.ASKS.contains(last.kind)) {
            return "REQUESTER_REPLY";
        }
        if (last.kind == RequestMessageKind.QUESTION) {
            return "OFFICER_ANSWER";
        }
        return "REQUESTER_DECISION";
    }

    /** What the requester is told of a decision: the recommendation, its text, the vote and where it was taken. */
    private Map<String, Object> decisionSummary(UUID decisionId) {
        return Rows.camel(jdbc.queryForMap("""
                SELECT d.item_type, d.recommendation_code, d.recommendation_text, d.votes_for, d.votes_against,
                       d.votes_abstained, d.issued_at, s.session_number, s.scheduled_at AS session_at
                  FROM decision d LEFT JOIN committee_session s ON s.id = d.session_id
                 WHERE d.id = ?
                """, decisionId));
    }

    /** The file's latest issued recommendation, the one an outcome reports. */
    private Optional<UUID> issuedDecision(UUID fileId) {
        return jdbc.queryForList("""
                SELECT id FROM decision WHERE file_id = ? AND status = 'ISSUED' ORDER BY issued_at DESC LIMIT 1
                """, UUID.class, fileId).stream().findFirst();
    }

    /** False for types (e.g. ToR review) that may be submitted without supporting documents. */
    private boolean documentsRequired(String itemType) {
        var cfg = config.snapshot();
        if (!cfg.has(ConfigKeys.REQUEST_DOCUMENTS_OPTIONAL_TYPES)) {
            return true;
        }
        return !cfg.getStrings(ConfigKeys.REQUEST_DOCUMENTS_OPTIONAL_TYPES).contains(itemType);
    }

    private List<Map<String, Object>> documentRows(UUID requestId) {
        return Rows.camel(jdbc.queryForList("""
                SELECT id, file_name, content_type, size_bytes, uploaded_at, message_id
                  FROM request_document WHERE request_id = ? ORDER BY uploaded_at
                """, requestId));
    }

    /** What the requester may follow: the file's number and stage, and the next session it is on. */
    private Map<String, Object> fileProgress(PtcRequest r) {
        if (r.fileId == null) {
            return null;
        }
        Map<String, Object> f = new LinkedHashMap<>(Rows.camel(jdbc.queryForMap("""
                SELECT p.id, p.file_number, p.stage, p.closed_at, c.code AS committee_code, c.name AS committee_name
                  FROM proc_file p JOIN committee c ON c.id = p.committee_id WHERE p.id = ?
                """, r.fileId)));
        List<Map<String, Object>> next = Rows.camel(jdbc.queryForList("""
                SELECT s.session_number, s.scheduled_at
                  FROM agenda_item a JOIN committee_session s ON s.id = a.session_id
                 WHERE a.file_id = ? AND s.status IN ('PLANNED', 'IN_PROGRESS')
                 ORDER BY s.scheduled_at LIMIT 1
                """, r.fileId));
        f.put("nextSession", next.isEmpty() ? null : next.get(0));
        return f;
    }

    // ------------------------------------------------------------ requester

    private void apply(PtcRequest r, RequestInput in) {
        List<String> types = new ArrayList<>();
        config.snapshot().get(ConfigKeys.REQUEST_TYPES).forEach(n -> types.add(n.asText()));
        if (in.itemType() == null || !types.contains(in.itemType())) {
            throw ApiException.badRequest("request.invalid_type", "Choose a type of request", Map.of("allowed", types));
        }
        // An amendment or extension is named after its contract; other requests carry the requester's title.
        boolean named = NEEDS_CONTRACT.contains(in.itemType());
        if ((!named && blank(in.title())) || blank(in.description())) {
            throw ApiException.badRequest("request.invalid", "Give a title and describe the request");
        }
        r.itemType = in.itemType();
        if (!named) r.title = in.title().trim();
        r.description = in.description().trim();
        // Only an amendment or extension names a contract; other types never carry one.
        if (in.contractId() == null || !NEEDS_CONTRACT.contains(r.itemType)) {
            r.contractId = null;
            r.contractRef = null;
        } else if (!in.contractId().equals(r.contractId)) {
            // Only a contract of the consultant's own financing agency.
            String agency = users.findById(access.userId()).map(u -> u.financingAgency).orElse(null);
            r.contractRef = jdbc.queryForList("SELECT contract_ref FROM contract WHERE id = ? AND financing_agency = ?",
                    String.class, in.contractId(), agency).stream().findFirst()
                    .orElseThrow(() -> ApiException.badRequest("request.invalid_contract",
                            "Choose one of the contracts of your financing agency"));
            r.contractId = in.contractId();
        }
        if (named) r.title = contractTitle(r);
        r.tenderRef = blank(in.tenderRef()) ? null : in.tenderRef().trim();
        // An extension names the date asked for and its ground; the description is the details of the ground.
        if ("D".equals(r.itemType)) {
            r.requestedCompletionDate = in.requestedCompletionDate();
            r.extensionGround = blank(in.extensionGround()) ? null : in.extensionGround().trim();
            if (r.extensionGround != null && !extensionGrounds().contains(r.extensionGround)) {
                throw ApiException.badRequest("request.invalid_ground", "Choose one of the extension grounds");
            }
            // "Other" is described in a few words; any other ground needs no description.
            r.extensionGroundOther = OTHER_GROUND.equals(r.extensionGround) && !blank(in.extensionGroundOther())
                    ? in.extensionGroundOther().trim() : null;
            if (r.extensionGroundOther != null && r.extensionGroundOther.length() > OTHER_GROUND_MAX) {
                throw ApiException.badRequest("request.extension_ground_other_too_long",
                        "Describe the ground in at most " + OTHER_GROUND_MAX + " characters", Map.of("max", OTHER_GROUND_MAX));
            }
            requireLaterThanContract(r);
        } else {
            r.requestedCompletionDate = null;
            r.extensionGround = null;
            r.extensionGroundOther = null;
        }
        if (in.committeeId() != null && !in.committeeId().equals(r.committeeId) && !activeCommittee(in.committeeId())) {
            throw ApiException.badRequest("request.invalid_committee", "Choose one of the institution's active tender committees");
        }
        r.committeeId = in.committeeId();
    }

    /** "Extension of contract 0003 — RDAP-TLeader"; just "Extension" until the contract is chosen. */
    private String contractTitle(PtcRequest r) {
        String kind = "C".equals(r.itemType) ? "Amendment" : "Extension";
        if (r.contractId == null) {
            return kind;
        }
        String title = jdbc.queryForList("SELECT title FROM contract WHERE id = ?", String.class, r.contractId)
                .stream().findFirst().orElse(null);
        return kind + " of contract " + r.contractRef + (blank(title) ? "" : " — " + title);
    }

    private List<String> extensionGrounds() {
        List<String> codes = new ArrayList<>();
        config.snapshot().get(ConfigKeys.EXTENSION_GROUNDS).forEach(n -> codes.add(n.path("code").asText()));
        return codes;
    }

    @Override
    public List<String> grounds() {
        requireRequester();
        return extensionGrounds();
    }

    /** Active and its period has started: a committee scheduled to follow one of the same name is not yet addressable. */
    private static final String IN_SERVICE = """
            c.status = 'ACTIVE' AND EXISTS (SELECT 1 FROM committee_period cp
                WHERE cp.committee_id = c.id AND cp.starts_on <= (now() AT TIME ZONE 'Africa/Kigali')::date)""";

    private boolean activeCommittee(UUID committeeId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM committee c WHERE c.id = ? AND " + IN_SERVICE + ")", Boolean.class, committeeId));
    }

    @Override
    public List<Map<String, Object>> committees() {
        requireRequester();
        return Rows.camel(jdbc.queryForList("""
                SELECT c.id, c.code, c.name,
                       (SELECT u.full_name FROM committee_membership m JOIN app_user u ON u.id = m.user_id
                         WHERE m.committee_id = c.id AND m.status = 'ACTIVE' AND m.role = 'CHAIRPERSON' LIMIT 1) AS chairperson_name
                  FROM committee c WHERE %s ORDER BY c.code
                """.formatted(IN_SERVICE)));
    }

    @Override
    @Transactional
    public PtcRequest create(RequestInput in) {
        requireRequester();
        PtcRequest r = new PtcRequest();
        apply(r, in);
        int year = Time.today().getYear();
        r.requestNumber = "REQ-%d/%04d".formatted(year, numbering.next("REQ:" + year));
        r.requesterId = access.userId();
        requests.saveAndFlush(r);
        audit.created("ptc_request", r.id, r);
        return r;
    }

    @Override
    @Transactional
    public PtcRequest update(UUID id, RequestInput in) {
        PtcRequest r = editable(id);
        if (in.version() != null && !in.version().equals(r.version)) {
            throw ApiException.conflict("concurrent_modification", "Reload and try again");
        }
        var before = audit.snapshot(r);
        apply(r, in);
        requests.saveAndFlush(r);
        audit.updated("ptc_request", r.id, before, r);
        return r;
    }

    @Override
    @Transactional
    public PtcRequest submit(UUID id, boolean declarationConfirmed) {
        PtcRequest r = editable(id);
        long attached = documents.countByRequestId(r.id);
        // The declaration covers attached documents; a request without any has nothing to declare.
        if (attached > 0 && !declarationConfirmed) {
            throw ApiException.badRequest("request.declaration_required",
                    "Confirm that the documents contain no bid documents, bidder submissions or prices");
        }
        int min = documentsRequired(r.itemType) ? config.snapshot().getInt(ConfigKeys.REQUEST_MIN_DOCUMENTS) : 0;
        if (attached < min) {
            throw ApiException.rule("request.documents_required", "Attach the supporting documents before submitting",
                    Map.of("min", min));
        }
        if (NEEDS_CONTRACT.contains(r.itemType) && r.contractId == null) {
            throw ApiException.badRequest("request.contract_required",
                    "Choose the contract the amendment or extension is about");
        }
        if ("D".equals(r.itemType)) {
            requireExtensionFields(r);
        }
        if (NEEDS_CONTRACT.contains(r.itemType)) {
            requireNoChangeInProgress(r);
        }
        if (r.committeeId == null) {
            throw ApiException.badRequest("request.committee_required", "Choose the tender committee to address the request to");
        }
        if (!activeCommittee(r.committeeId)) {
            throw ApiException.rule("request.committee_inactive", "This committee is no longer active; choose another one");
        }
        var before = audit.snapshot(r);
        Instant now = Instant.now();
        r.status = RequestStatus.SUBMITTED;
        r.declaredAt = now;
        r.submittedAt = now;
        requests.saveAndFlush(r);
        audit.record("SUBMIT_REQUEST", "ptc_request", r.id, before, r);
        String requester = users.findById(r.requesterId).map(u -> u.fullName).orElse("");
        for (UUID officer : jdbc.queryForList("""
                SELECT DISTINCT m.user_id FROM committee_membership m
                 WHERE m.committee_id = ? AND m.status = 'ACTIVE' AND m.role <> 'MEMBER'
                """, UUID.class, r.committeeId)) {
            notifications.notify(officer, "REQUEST_SUBMITTED", List.of(r.requestNumber, r.title, requester),
                    "/requests/" + r.id, "ptc_request", r.id, "REQUEST_SUBMITTED:" + r.id + ":" + now.toEpochMilli());
        }
        return r;
    }

    @Override
    @Transactional
    public PtcRequest withdraw(UUID id) {
        PtcRequest r = own(id);
        if (r.status == RequestStatus.ACCEPTED || r.status == RequestStatus.WITHDRAWN) {
            throw ApiException.rule("request.not_withdrawable", "This request can no longer be withdrawn");
        }
        var before = audit.snapshot(r);
        r.status = RequestStatus.WITHDRAWN;
        requests.saveAndFlush(r);
        audit.record("WITHDRAW_REQUEST", "ptc_request", r.id, before, r);
        return r;
    }

    @Override
    @Transactional
    public RequestDocument upload(UUID id, String fileName, String contentType, byte[] content) {
        PtcRequest r = own(id);
        // Before submission the request's own documents; once it is a file, only in answer to the committee's ask.
        UUID askId = EDITABLE.contains(r.status) ? null : openAsk(r)
                .orElseThrow(() -> ApiException.rule("request.not_editable", "Only a draft or returned request can be changed"));
        ConfigSnapshot cfg = config.snapshot();
        int max = cfg.getInt(ConfigKeys.REQUEST_MAX_DOCUMENTS);
        if (documents.countByRequestId(r.id) >= max) {
            throw ApiException.rule("request.too_many_documents", "A request takes at most " + max + " documents",
                    Map.of("max", max));
        }
        checkContent(cfg, contentType, content);
        RequestDocument d = new RequestDocument();
        d.requestId = r.id;
        d.fileName = safeName(fileName);
        d.contentType = contentType;
        d.sizeBytes = content.length;
        d.sha256 = sha256(content);
        d.content = content;
        d.uploadedBy = access.userId();
        d.messageId = askId;
        documents.saveAndFlush(d);
        audit.record("UPLOAD_DOCUMENT", "request_document", d.id, null,
                Map.of("requestId", r.id, "fileName", d.fileName, "sizeBytes", d.sizeBytes, "sha256", d.sha256));
        return d;
    }

    /** Size and format limits of request documents (configured), content checked against the declared type. */
    private static void checkContent(ConfigSnapshot cfg, String contentType, byte[] content) {
        long maxBytes = cfg.get(ConfigKeys.REQUEST_MAX_DOCUMENT_BYTES).asLong();
        if (content == null || content.length == 0) {
            throw ApiException.badRequest("request.document_empty", "The document is empty");
        }
        if (content.length > maxBytes) {
            throw ApiException.rule("request.document_too_large", "The document is too large",
                    Map.of("maxMb", maxBytes / (1024 * 1024)));
        }
        List<String> types = cfg.getStrings(ConfigKeys.REQUEST_DOCUMENT_TYPES);
        if (contentType == null || !types.contains(contentType) || !DocumentSignatures.matches(contentType, content)) {
            throw ApiException.rule("request.document_type", "Attach PDF, Word, Excel or image documents only");
        }
    }

    // ------------------------------------------------------ signed minutes

    /** The request whose issued decision is waiting to be sent, for an officer of its committee. */
    private PtcRequest decisionToSend(UUID id) {
        PtcRequest r = requests.findById(id).filter(x -> x.status == RequestStatus.ACCEPTED && x.fileId != null)
                .orElseThrow(() -> ApiException.notFound("Request"));
        access.requireSecretarial(r.committeeId);
        RequestMessage last = messages.findFirstByRequestIdOrderByCreatedAtDescIdDesc(r.id).orElse(null);
        if (!"COMMITTEE".equals(turn(r, last)) || issuedDecision(r.fileId).isEmpty()) {
            throw ApiException.rule("request.minutes_not_now",
                    "Signed minutes are attached once the decision is issued, before it is sent");
        }
        return r;
    }

    @Override
    @Transactional
    public RequestMinutes uploadMinutes(UUID id, String fileName, String contentType, byte[] content,
                                        boolean declarationConfirmed) {
        PtcRequest r = decisionToSend(id);
        if (!declarationConfirmed) {
            throw ApiException.badRequest("request.declaration_required",
                    "Confirm that the documents contain no bid documents, bidder submissions or prices");
        }
        if (signedMinutes.findByRequestIdAndMessageIdIsNull(r.id).isPresent()) {
            throw ApiException.rule("request.minutes_attached", "Signed minutes are already attached: remove them first");
        }
        checkContent(config.snapshot(), contentType, content);
        RequestMinutes m = new RequestMinutes();
        m.requestId = r.id;
        m.decisionId = issuedDecision(r.fileId).orElseThrow();
        m.fileName = safeName(fileName);
        m.contentType = contentType;
        m.sizeBytes = content.length;
        m.sha256 = sha256(content);
        m.content = content;
        m.uploadedBy = access.userId();
        m.declaredAt = Instant.now();
        signedMinutes.saveAndFlush(m);
        audit.record("UPLOAD_SIGNED_MINUTES", "request_minutes", m.id, null, Map.of("requestId", r.id,
                "decisionId", m.decisionId, "fileName", m.fileName, "sizeBytes", m.sizeBytes, "sha256", m.sha256));
        return m;
    }

    @Override
    @Transactional
    public RequestMinutes generateMinutes(UUID id) {
        PtcRequest r = decisionToSend(id);
        if (signedMinutes.findByRequestIdAndMessageIdIsNull(r.id).isPresent()) {
            throw ApiException.rule("request.minutes_attached", "Minutes are already attached: remove them first");
        }
        UUID decisionId = issuedDecision(r.fileId).orElseThrow();
        AppUser requester = users.findById(r.requesterId).orElseThrow(() -> ApiException.notFound("User"));
        ProcFile f = procFiles.findById(r.fileId).orElseThrow(() -> ApiException.notFound("File"));
        Download doc = recommendationMinutes.generate(decisionId, new RecommendationAddressee(r.requestNumber,
                r.submittedAt, requester.fullName, jdbc.queryForObject(
                        "SELECT requester_position FROM app_user WHERE id = ?", String.class, requester.id),
                f.title, f.tenderRef != null ? f.tenderRef : r.tenderRef, f.fileNumber));
        RequestMinutes m = new RequestMinutes();
        m.requestId = r.id;
        m.decisionId = decisionId;
        m.source = "GENERATED";
        m.fileName = doc.filename();
        m.contentType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        m.sizeBytes = doc.bytes().length;
        m.sha256 = sha256(doc.bytes());
        m.content = doc.bytes();
        m.uploadedBy = access.userId();
        m.declaredAt = Instant.now();
        signedMinutes.saveAndFlush(m);
        audit.record("GENERATE_RECOMMENDATION_MINUTES", "request_minutes", m.id, null, Map.of("requestId", r.id,
                "decisionId", decisionId, "fileName", m.fileName, "sizeBytes", m.sizeBytes, "sha256", m.sha256));
        return m;
    }

    @Override
    @Transactional
    public void deleteMinutes(UUID id, UUID minutesId) {
        PtcRequest r = decisionToSend(id);
        RequestMinutes m = signedMinutes.findById(minutesId)
                .filter(x -> x.requestId.equals(r.id) && x.messageId == null)
                .orElseThrow(() -> ApiException.notFound("Minutes"));
        signedMinutes.delete(m);
        audit.record("DELETE", "request_minutes", m.id,
                Map.of("requestId", r.id, "fileName", m.fileName, "sha256", m.sha256), null);
    }

    @Override
    public RequestMinutes minutes(UUID id, UUID minutesId) {
        PtcRequest r = readable(id);
        boolean reviewer = !r.requesterId.equals(access.userId());
        // The requester sees them only once sent with the decision.
        return signedMinutes.findById(minutesId)
                .filter(x -> x.requestId.equals(r.id) && (reviewer || x.messageId != null))
                .orElseThrow(() -> ApiException.notFound("Minutes"));
    }

    @Override
    @Transactional
    public void deleteDocument(UUID id, UUID documentId) {
        PtcRequest r = own(id);
        UUID askId = EDITABLE.contains(r.status) ? null : openAsk(r)
                .orElseThrow(() -> ApiException.rule("request.not_editable", "Only a draft or returned request can be changed"));
        // Only what has not been sent yet: the draft's documents, or those added for the open ask.
        RequestDocument d = documents.findById(documentId)
                .filter(x -> x.requestId.equals(r.id) && java.util.Objects.equals(x.messageId, askId))
                .orElseThrow(() -> ApiException.notFound("Document"));
        documents.delete(d);
        audit.record("DELETE", "request_document", d.id,
                Map.of("requestId", r.id, "fileName", d.fileName, "sha256", d.sha256), null);
    }

    @Override
    public RequestDocument document(UUID id, UUID documentId) {
        PtcRequest r = readable(id);
        return documents.findById(documentId).filter(x -> x.requestId.equals(r.id))
                .orElseThrow(() -> ApiException.notFound("Document"));
    }

    // -------------------------------------------------------------- officers

    /**
     * One amendment or extension at a time per contract: none may be submitted while another request
     * for the same contract is submitted, or accepted with its file still open.
     */
    private void requireNoChangeInProgress(PtcRequest r) {
        // Lock the contract so that two submissions for it cannot both pass the check.
        jdbc.queryForList("SELECT id FROM contract WHERE id = ? FOR UPDATE", UUID.class, r.contractId);
        jdbc.queryForList("""
                SELECT x.request_number AS ref FROM ptc_request x
                  LEFT JOIN proc_file f ON f.id = x.file_id
                 WHERE x.contract_id = ? AND x.id <> ? AND x.item_type IN ('C', 'D')
                   AND (x.status = 'SUBMITTED' OR (x.status = 'ACCEPTED' AND f.closed_at IS NULL))
                UNION ALL
                SELECT f.file_number FROM proc_file f
                 WHERE f.contract_id = ? AND f.item_type IN ('C', 'D') AND f.closed_at IS NULL
                   AND NOT EXISTS (SELECT 1 FROM ptc_request x WHERE x.file_id = f.id)
                 LIMIT 1
                """, String.class, r.contractId, r.id, r.contractId).stream().findFirst().ifPresent(ref -> {
            throw ApiException.rule("request.contract_change_in_progress",
                    "Another amendment or extension of this contract is in progress (" + ref + ")",
                    Map.of("contract", r.contractRef, "reference", ref));
        });
    }

    /** The date asked for and the ground, the date after the contract's current completion date. */
    private void requireExtensionFields(PtcRequest r) {
        if (r.requestedCompletionDate == null) {
            throw ApiException.badRequest("request.extension_date_required", "Give the requested new completion date");
        }
        if (r.extensionGround == null) {
            throw ApiException.badRequest("request.extension_ground_required", "Choose the ground for the extension");
        }
        if (OTHER_GROUND.equals(r.extensionGround) && blank(r.extensionGroundOther)) {
            throw ApiException.badRequest("request.extension_ground_other_required", "Describe the other ground");
        }
        requireLaterThanContract(r);
    }

    /** An extension asks for a date after the contract's current completion date (the original one, or as already extended). */
    private void requireLaterThanContract(PtcRequest r) {
        if (r.requestedCompletionDate == null || r.contractId == null) {
            return;
        }
        LocalDate current = jdbc.queryForList("SELECT current_completion_date FROM contract WHERE id = ?",
                LocalDate.class, r.contractId).stream().findFirst().orElse(null);
        if (current != null && !r.requestedCompletionDate.isAfter(current)) {
            throw ApiException.rule("request.extension_date_not_later",
                    "The requested date must be after the contract's current completion date",
                    Map.of("completionDate", current));
        }
    }

    @Override
    @Transactional
    public PtcRequest accept(UUID id, AcceptRequest in) {
        PtcRequest r = requests.findById(id).filter(x -> x.status != RequestStatus.DRAFT)
                .orElseThrow(() -> ApiException.notFound("Request"));
        // The requester chose the committee; only older requests without one let the officer choose.
        UUID committeeId = r.committeeId != null ? r.committeeId : in.committeeId();
        if (committeeId == null) {
            throw ApiException.badRequest("request.committee_required", "Choose the committee that will examine it");
        }
        if (in.committeeId() != null && !in.committeeId().equals(committeeId)) {
            throw ApiException.rule("request.other_committee", "This request is addressed to another committee");
        }
        access.requireActingChair(committeeId);
        if (r.status != RequestStatus.SUBMITTED) {
            throw ApiException.conflict("request.decided", "This request has already been decided");
        }
        if ("D".equals(r.itemType)) {
            requireExtensionFields(r);
        }
        boolean referral = "H".equals(r.itemType);
        ProcFile f = files.createFromRequest(new FileRequest(committeeId, r.itemType, r.tenderRef, contractOf(r),
                blank(in.title()) ? r.title : in.title(), null, null, in.procurementOfficerId(),
                Time.localDate(r.submittedAt), in.targetDate(),
                referral ? r.requestNumber : null, referral ? r.description : null, null, null));
        var before = audit.snapshot(r);
        r.status = RequestStatus.ACCEPTED;
        r.committeeId = committeeId;
        r.fileId = f.id;
        r.decidedBy = access.userId();
        r.decidedAt = Instant.now();
        requests.saveAndFlush(r);
        audit.record("ACCEPT_REQUEST", "ptc_request", r.id, before, r);
        // The extension record comes from the request; it is received on the day it is accepted.
        if ("D".equals(r.itemType) && f.contractId != null) {
            // An "Other" ground reaches the committee with its short description ahead of the details.
            String details = r.extensionGroundOther == null ? r.description : r.extensionGroundOther + "\n\n" + r.description;
            contractChanges.openExtensionFromRequest(f.id, r.requestedCompletionDate, r.extensionGround, details,
                    Time.today());
        }
        notifications.notify(r.requesterId, "REQUEST_ACCEPTED", List.of(r.requestNumber, f.fileNumber),
                "/requests/" + r.id, "ptc_request", r.id, "REQUEST_ACCEPTED:" + r.id);
        return r;
    }

    /**
     * The contract the requester chose: only amendments and extensions concern a contract.
     * Older requests typed a reference, matched against the register; without a match
     * the file has none (it can be linked later).
     */
    private UUID contractOf(PtcRequest r) {
        if (!NEEDS_CONTRACT.contains(r.itemType)) {
            return null;
        }
        if (r.contractId != null) {
            return r.contractId;
        }
        if (blank(r.contractRef)) {
            return null;
        }
        return jdbc.queryForList("""
                SELECT id FROM contract WHERE lower(trim(contract_ref)) = lower(trim(?)) ORDER BY created_at LIMIT 1
                """, UUID.class, r.contractRef).stream().findFirst().orElse(null);
    }

    @Override
    @Transactional
    public PtcRequest schedule(UUID id, ScheduleRequest in) {
        if (in.sessionId() == null) {
            throw ApiException.badRequest("request.session_required", "Choose the session");
        }
        UUID committeeId = jdbc.queryForList("SELECT committee_id FROM committee_session WHERE id = ?", UUID.class, in.sessionId())
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Session"));
        PtcRequest r = accept(id, new AcceptRequest(committeeId, in.procurementOfficerId(), null, null));
        agenda.add(in.sessionId(), new AddItem(r.fileId, r.itemType, null, null, in.activities()));
        return r;
    }

    @Override
    @Transactional
    public PtcRequest returnToRequester(UUID id, String reason) {
        PtcRequest r = requests.findById(id).filter(x -> x.status != RequestStatus.DRAFT)
                .orElseThrow(() -> ApiException.notFound("Request"));
        if (r.committeeId != null) {
            access.requireActingChair(r.committeeId);
        } else {
            requireOfficerAnywhere();
        }
        if (r.status != RequestStatus.SUBMITTED) {
            throw ApiException.conflict("request.decided", "This request has already been decided");
        }
        if (blank(reason)) {
            throw ApiException.badRequest("request.reason_required", "Say why the request is returned");
        }
        var before = audit.snapshot(r);
        r.status = RequestStatus.RETURNED;
        r.decisionNote = reason.trim();
        r.decidedBy = access.userId();
        r.decidedAt = Instant.now();
        requests.saveAndFlush(r);
        audit.record("RETURN_REQUEST", "ptc_request", r.id, before, r);
        notifications.notify(r.requesterId, "REQUEST_RETURNED", List.of(r.requestNumber, r.decisionNote),
                "/requests/" + r.id, "ptc_request", r.id, "REQUEST_RETURNED:" + r.id + ":" + r.decidedAt.toEpochMilli());
        return r;
    }

    @Override
    public Map<String, Object> forFile(UUID fileId) {
        fileAccess.read(fileId);
        return requests.findByFileId(fileId).map(r -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", r.id);
            out.put("requestNumber", r.requestNumber);
            out.put("requesterName", users.findById(r.requesterId).map(u -> u.fullName).orElse(null));
            out.put("submittedAt", r.submittedAt);
            out.put("description", r.description);
            out.put("documents", documentRows(r.id));
            // Signed minutes of the decisions on this file: sent with a decision, or attached and waiting.
            out.put("signedMinutes", Rows.camel(jdbc.queryForList("""
                    SELECT m.id, m.file_name, m.size_bytes, m.uploaded_at, u.full_name AS uploaded_by_name, m.source,
                           msg.created_at AS sent_at, s.session_number
                      FROM request_minutes m JOIN app_user u ON u.id = m.uploaded_by
                      LEFT JOIN request_message msg ON msg.id = m.message_id
                      LEFT JOIN decision d ON d.id = m.decision_id
                      LEFT JOIN committee_session s ON s.id = d.session_id
                     WHERE m.request_id = ? ORDER BY m.uploaded_at
                    """, r.id)));
            return out;
        }).orElse(null);
    }

    @Override
    public RequestMinutes minutesForFile(UUID fileId, UUID minutesId) {
        fileAccess.read(fileId);
        UUID requestId = requests.findByFileId(fileId).map(r -> r.id).orElseThrow(() -> ApiException.notFound("Minutes"));
        return signedMinutes.findById(minutesId).filter(m -> m.requestId.equals(requestId))
                .orElseThrow(() -> ApiException.notFound("Minutes"));
    }

    // -------------------------------------------- exchange with the requester

    /** The committee's ask the requester has not answered yet, if that is the latest message. */
    private Optional<UUID> openAsk(PtcRequest r) {
        if (r.status != RequestStatus.ACCEPTED || r.fileId == null) {
            return Optional.empty();
        }
        return messages.findFirstByRequestIdOrderByCreatedAtDescIdDesc(r.id)
                .filter(m -> RequestMessageKind.ASKS.contains(m.kind)).map(m -> m.id);
    }

    @Override
    @Transactional
    public RequestMessage send(UUID id, MessageInput in) {
        RequestMessageKind kind = Enums.parse(RequestMessageKind.class, in.kind());
        if (kind == null) {
            throw ApiException.badRequest("request.message_kind", "Choose what to send");
        }
        PtcRequest r = requests.findById(id).filter(x -> x.status == RequestStatus.ACCEPTED && x.fileId != null)
                .orElseThrow(() -> ApiException.notFound("Request"));
        boolean fromRequester = Set.of(RequestMessageKind.REPLY, RequestMessageKind.QUESTION, RequestMessageKind.ACCEPTED)
                .contains(kind);
        if (fromRequester) {
            own(id);
        } else {
            access.requireActingChair(r.committeeId);
        }
        ProcFile f = procFiles.findById(r.fileId).orElseThrow(() -> ApiException.notFound("File"));
        RequestMessage last = messages.findFirstByRequestIdOrderByCreatedAtDescIdDesc(r.id).orElse(null);
        String turn = turn(r, last);
        String text = blank(in.message()) ? null : in.message().trim();
        RequestMessage m = new RequestMessage();
        m.requestId = r.id;
        m.fileId = f.id;
        m.kind = kind;
        m.message = text;
        m.authorId = access.userId();
        RequestMinutes minutesToSend = null;
        switch (kind) {
            // The outcome is the committee's issued decision, never chosen again by hand.
            case APPROVED, NOT_APPROVED -> throw ApiException.badRequest("request.message_kind",
                    "Send the committee's issued decision");
            case DECISION -> {
                requireTurn(turn, "COMMITTEE");
                m.decisionId = issuedDecision(f.id).orElseThrow(() -> ApiException.rule("request.recommendation_not_issued",
                        "The committee's recommendation must be voted and issued before the outcome is sent"));
                UUID decisionId = m.decisionId;
                minutesToSend = signedMinutes.findByRequestIdAndMessageIdIsNull(r.id)
                        .filter(x -> x.decisionId.equals(decisionId))
                        .orElseThrow(() -> ApiException.rule("request.minutes_required",
                                "Attach the signed minutes of the session before sending the decision"));
            }
            case CLARIFICATION_NEEDED, DOCUMENTS_NEEDED -> {
                requireTurn(turn, "COMMITTEE");
                if (issuedDecision(f.id).isPresent()) {
                    throw ApiException.rule("request.decision_issued",
                            "The committee has issued its decision: send it to the requester");
                }
                if (kind == RequestMessageKind.CLARIFICATION_NEEDED) {
                    requireText(text, "request.message_required", "Write the question");
                }
            }
            case ANSWER -> {
                requireTurn(turn, "OFFICER_ANSWER");
                requireText(text, "request.message_required", "Write the answer");
            }
            case REPLY -> {
                requireTurn(turn, "REQUESTER_REPLY");
                long added = documents.countByMessageId(last.id);
                if (last.kind == RequestMessageKind.DOCUMENTS_NEEDED && added == 0) {
                    throw ApiException.rule("request.documents_required", "Attach the supporting documents before submitting",
                            Map.of("min", 1));
                }
                if (last.kind == RequestMessageKind.CLARIFICATION_NEEDED && text == null && added == 0) {
                    throw ApiException.badRequest("request.message_required", "Write the answer");
                }
                if (added > 0 && !Boolean.TRUE.equals(in.declarationConfirmed())) {
                    throw ApiException.badRequest("request.declaration_required",
                            "Confirm that the documents contain no bid documents, bidder submissions or prices");
                }
            }
            case QUESTION -> {
                requireTurn(turn, "REQUESTER_DECISION");
                requireText(text, "request.message_required", "Write the question");
            }
            case ACCEPTED -> requireTurn(turn, "REQUESTER_DECISION");
        }
        messages.saveAndFlush(m);
        audit.record("REQUEST_" + kind.name(), "request_message", m.id, null, m);
        if (minutesToSend != null) {
            jdbc.update("UPDATE request_minutes SET message_id = ? WHERE id = ?", m.id, minutesToSend.id);
        }
        switch (kind) {
            case DECISION -> stages.move(f, FileStages.SENT_TO_REQUESTER, "Decision sent to the requester");
            case CLARIFICATION_NEEDED, DOCUMENTS_NEEDED -> stages.move(f, FileStages.AWAITING_REQUESTER,
                    kind == RequestMessageKind.CLARIFICATION_NEEDED ? "Clarification asked of the requester"
                            : "More documents asked of the requester");
            case REPLY -> stages.move(f, FileStages.UNDER_REVIEW, "The requester answered");
            case ACCEPTED -> stages.move(f, FileStages.CLOSED, "Outcome accepted by the requester");
            default -> {
            }
        }
        // For a file from a request, sending the outcome is what makes an amendment or extension take effect.
        if (kind == RequestMessageKind.DECISION && f.contractId != null
                && NEEDS_CONTRACT.contains(f.itemType)) {
            contractChanges.reconcileContractById(f.contractId);
        }
        notifyAbout(r, f, m);
        return m;
    }

    private void notifyAbout(PtcRequest r, ProcFile f, RequestMessage m) {
        String link = "/requests/" + r.id;
        String dedupe = m.kind.name() + ":" + m.id;
        String text = m.message == null ? "" : m.message;
        switch (m.kind) {
            case DECISION -> notifications.notify(r.requesterId, "REQUEST_OUTCOME_DECISION",
                    List.of(r.requestNumber, r.title, recommendationText(m.decisionId), text), link, "ptc_request", r.id, dedupe);
            case APPROVED, NOT_APPROVED -> {
            }
            case CLARIFICATION_NEEDED, DOCUMENTS_NEEDED -> notifications.notify(r.requesterId, "REQUEST_" + m.kind.name(),
                    List.of(r.requestNumber, r.title, text), link, "ptc_request", r.id, dedupe);
            case ANSWER -> notifications.notify(r.requesterId, "REQUEST_ANSWERED",
                    List.of(r.requestNumber, r.title, text), link, "ptc_request", r.id, dedupe);
            case REPLY, QUESTION, ACCEPTED -> {
                String requester = users.findById(r.requesterId).map(u -> u.fullName).orElse("");
                for (UUID officer : jdbc.queryForList("""
                        SELECT DISTINCT m.user_id FROM committee_membership m
                         WHERE m.committee_id = ? AND m.status = 'ACTIVE' AND m.role <> 'MEMBER'
                        """, UUID.class, f.committeeId)) {
                    notifications.notify(officer, "REQUEST_REQUESTER_" + m.kind.name(),
                            List.of(r.requestNumber, r.title, requester, f.fileNumber, text), link, "ptc_request", r.id, dedupe);
                }
            }
        }
    }

    private String recommendationText(UUID decisionId) {
        return jdbc.queryForObject("SELECT recommendation_text FROM decision WHERE id = ?", String.class, decisionId);
    }

    private static void requireTurn(String turn, String expected) {
        if (!expected.equals(turn)) {
            throw ApiException.conflict("request.not_your_turn", "This cannot be sent now");
        }
    }

    private static void requireText(String text, String code, String message) {
        if (text == null) {
            throw ApiException.badRequest(code, message);
        }
    }

    // --------------------------------------------------------------- helpers

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    static String safeName(String name) {
        return Uploads.safeName(name);
    }

    private static String sha256(byte[] content) {
        return Uploads.sha256(content);
    }
}
