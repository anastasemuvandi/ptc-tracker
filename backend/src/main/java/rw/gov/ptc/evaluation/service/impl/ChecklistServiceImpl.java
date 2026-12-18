package rw.gov.ptc.evaluation.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.config.component.ConfigKeys;
import rw.gov.ptc.config.service.ConfigService;
import rw.gov.ptc.evaluation.component.FileAccess;
import rw.gov.ptc.evaluation.entity.ChecklistResponse;
import rw.gov.ptc.evaluation.repository.ChecklistResponseRepository;
import rw.gov.ptc.evaluation.service.ChecklistService;
import rw.gov.ptc.file.entity.ProcFile;
import rw.gov.ptc.tenancy.TenantContext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class ChecklistServiceImpl implements ChecklistService {

    private static final Set<String> ANSWERS = Set.of("YES", "NO", "NOT_APPLICABLE");

    private final FileAccess fileAccess;
    private final ChecklistResponseRepository responses;
    private final ConfigService config;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    public ChecklistServiceImpl(FileAccess fileAccess, ChecklistResponseRepository responses, ConfigService config,
                            AuditService audit, JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.fileAccess = fileAccess;
        this.responses = responses;
        this.config = config;
        this.audit = audit;
    }

    private List<String> items(ProcFile f) {
        JsonNode all = config.snapshot().get(ConfigKeys.CHECKLIST_ITEMS);
        JsonNode forType = all.get(f.itemType);
        if (forType == null || !forType.isArray() || forType.isEmpty()) {
            throw ApiException.rule("checklist.not_applicable", "This item type has no checklist",
                    Map.of("itemType", f.itemType));
        }
        List<String> codes = new ArrayList<>();
        forType.forEach(n -> codes.add(n.asText()));
        return codes;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> get(UUID fileId) {
        return view(fileAccess.read(fileId));
    }

    private Map<String, Object> view(ProcFile f) {
        List<String> codes = items(f);
        Map<String, ChecklistResponse> byCode = new LinkedHashMap<>();
        responses.findByFileId(f.id).forEach(r -> byCode.put(r.itemCode, r));
        List<Map<String, Object>> items = new ArrayList<>();
        int yes = 0;
        int no = 0;
        int na = 0;
        for (String code : codes) {
            ChecklistResponse r = byCode.get(code);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", code);
            m.put("labelKey", "checklist." + f.itemType + "." + code);
            m.put("answer", r == null ? null : r.answer);
            m.put("note", r == null ? null : r.note);
            m.put("answeredAt", r == null ? null : r.answeredAt);
            m.put("version", r == null ? null : r.version);
            items.add(m);
            if (r != null) {
                switch (r.answer) {
                    case "YES" -> yes++;
                    case "NO" -> no++;
                    default -> na++;
                }
            }
        }
        int answered = yes + no + na;
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", codes.size());
        summary.put("answered", answered);
        summary.put("yes", yes);
        summary.put("no", no);
        summary.put("notApplicable", na);
        summary.put("complete", answered == codes.size());
        // Any "no" is a finding the recommendation must address.
        summary.put("findings", no);
        summary.put("suggestedOutcome", answered < codes.size() ? null
                : no == 0 ? "AS_SUBMITTED" : "WITH_CHANGES_OR_RETURN");
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> agenda = agenda(f.id);
        out.put("agenda", agenda);
        out.put("editable", agenda != null && "IN_PROGRESS".equals(agenda.get("sessionStatus")));
        out.put("fileId", f.id);
        out.put("itemType", f.itemType);
        out.put("items", items);
        out.put("summary", summary);
        return out;
    }

    /**
     * The session in which the committee reviews the file: the one in progress with the file on its agenda, else the
     * next planned one. Null when the file is on no open agenda.
     */
    private Map<String, Object> agenda(UUID fileId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT s.id AS session_id, s.session_number, s.status AS session_status, s.scheduled_at,
                       a.id AS agenda_item_id
                  FROM agenda_item a JOIN committee_session s ON s.id = a.session_id
                 WHERE a.file_id = ? AND a.status <> 'DEFERRED' AND s.status IN ('IN_PROGRESS', 'PLANNED')
                 ORDER BY (s.status = 'IN_PROGRESS') DESC, s.scheduled_at
                 LIMIT 1
                """, fileId);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> r = rows.get(0);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessionId", r.get("session_id"));
        out.put("sessionNumber", r.get("session_number"));
        out.put("sessionStatus", r.get("session_status"));
        out.put("scheduledAt", r.get("scheduled_at") instanceof java.sql.Timestamp ts ? ts.toInstant() : r.get("scheduled_at"));
        out.put("agendaItemId", r.get("agenda_item_id"));
        return out;
    }

    @Override
    @Transactional
    public Map<String, Object> answer(UUID fileId, String itemCode, String answer, String note, Long version) {
        ProcFile f = fileAccess.write(fileId);
        // The committee reviews the file in session: the checklist is answered while the file is on the agenda of a
        // session in progress, not when the file is registered.
        Map<String, Object> agenda = agenda(f.id);
        if (agenda == null || !"IN_PROGRESS".equals(agenda.get("sessionStatus"))) {
            throw ApiException.rule("checklist.not_in_session",
                    "The checklist is answered during the session, while the file is on its agenda",
                    agenda == null ? Map.of() : Map.of("session", agenda.get("sessionNumber")));
        }
        if (!items(f).contains(itemCode)) {
            throw ApiException.badRequest("checklist.unknown_item", "Unknown checklist item", Map.of("item", itemCode));
        }
        if (!ANSWERS.contains(answer)) {
            throw ApiException.badRequest("checklist.invalid_answer", "Answer YES, NO or NOT_APPLICABLE");
        }
        if (!"YES".equals(answer) && (note == null || note.isBlank())) {
            throw ApiException.badRequest("checklist.note_required", "Explain the finding");
        }
        ChecklistResponse r = responses.findByFileIdAndItemCode(f.id, itemCode).orElseGet(ChecklistResponse::new);
        boolean created = r.isNew();
        if (!created) {
            FileAccess.checkVersion(version, r.version);
        }
        var before = created ? null : audit.snapshot(r);
        r.fileId = f.id;
        r.itemCode = itemCode;
        r.answer = answer;
        r.note = note == null || note.isBlank() ? null : note.trim();
        r.answeredBy = TenantContext.userOrNull();
        r.answeredAt = Instant.now();
        responses.save(r);
        audit.record(created ? "CREATE" : "UPDATE", "checklist_response", r.id, before, r);
        return view(f);
    }
}
