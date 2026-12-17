package rw.gov.ptc.committee.service.impl;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.committee.dto.CommitteeNameInput;
import rw.gov.ptc.committee.entity.CommitteeName;
import rw.gov.ptc.committee.repository.CommitteeNameRepository;
import rw.gov.ptc.committee.repository.CommitteeRepository;
import rw.gov.ptc.committee.service.CommitteeNameService;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Rows;
import rw.gov.ptc.security.Access;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class CommitteeNameServiceImpl implements CommitteeNameService {

    private final CommitteeNameRepository names;
    private final CommitteeRepository committees;
    private final AuditService audit;
    private final Access access;
    private final JdbcTemplate jdbc;

    public CommitteeNameServiceImpl(CommitteeNameRepository names, CommitteeRepository committees, AuditService audit,
                                    Access access, JdbcTemplate jdbc) {
        this.names = names;
        this.committees = committees;
        this.audit = audit;
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public List<Map<String, Object>> list() {
        if (!access.canReadAllCommittees()) {
            access.requireCbm();
        }
        Map<UUID, List<Map<String, Object>>> periods = new LinkedHashMap<>();
        for (Map<String, Object> r : Rows.camel(jdbc.queryForList("""
                SELECT c.id, c.name_id, c.status, p.starts_on, coalesce(p.closed_on, p.ends_on) AS ends_on
                  FROM committee c
                  LEFT JOIN LATERAL (SELECT starts_on, ends_on, closed_on FROM committee_period
                                      WHERE committee_id = c.id ORDER BY starts_on DESC LIMIT 1) p ON true
                 ORDER BY p.starts_on
                """))) {
            UUID nameId = (UUID) r.remove("nameId");
            periods.computeIfAbsent(nameId, k -> new ArrayList<>()).add(r);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (CommitteeName n : names.findAllByOrderByNameAsc()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", n.id);
            m.put("name", n.name);
            m.put("code", n.code);
            m.put("version", n.version);
            m.put("committees", periods.getOrDefault(n.id, List.of()));
            out.add(m);
        }
        return out;
    }

    @Override
    @Transactional
    public CommitteeName create(CommitteeNameInput in) {
        access.requireCbm();
        String name = clean(in);
        if (names.existsByNameIgnoreCase(name)) {
            throw taken(name);
        }
        CommitteeName n = new CommitteeName();
        n.name = name;
        n.code = uniqueCode(name);
        n.createdBy = access.userId();
        save(n);
        audit.created("committee_name", n.id, n);
        return n;
    }

    @Override
    @Transactional
    public CommitteeName rename(UUID id, CommitteeNameInput in) {
        access.requireCbm();
        CommitteeName n = names.findById(id).orElseThrow(() -> ApiException.notFound("Committee name"));
        if (in.version() != null && !in.version().equals(n.version)) {
            throw ApiException.conflict("concurrent_modification", "Reload and try again");
        }
        String name = clean(in);
        if (names.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw taken(name);
        }
        var before = audit.snapshot(n);
        n.name = name;
        save(n);
        // The committees created from it carry the corrected name; codes (in session numbers) stay.
        jdbc.update("UPDATE committee SET name = ?, version = version + 1 WHERE name_id = ?", name, id);
        audit.updated("committee_name", n.id, before, n);
        return n;
    }

    @Override
    @Transactional
    public void delete(UUID id) {
        access.requireCbm();
        CommitteeName n = names.findById(id).orElseThrow(() -> ApiException.notFound("Committee name"));
        if (committees.countByNameId(id) > 0) {
            throw ApiException.rule("committee_name.in_use", "Committees were created from this name; it cannot be deleted",
                    Map.of("name", n.name));
        }
        var before = audit.snapshot(n);
        names.delete(n);
        names.flush();
        audit.record("DELETE", "committee_name", id, before, null);
    }

    private static String clean(CommitteeNameInput in) {
        String name = in == null || in.name() == null ? "" : in.name().trim().replaceAll("\\s+", " ");
        if (name.isEmpty()) {
            throw ApiException.badRequest("committee_name.required", "Give the committee name");
        }
        return name;
    }

    private static ApiException taken(String name) {
        return new ApiException(HttpStatus.CONFLICT, "committee_name.taken",
                "The committee name \"" + name + "\" already exists", Map.of("name", name));
    }

    /** The unique index also catches a name taken by a concurrent request. */
    private void save(CommitteeName n) {
        try {
            names.saveAndFlush(n);
        } catch (DataIntegrityViolationException e) {
            String cause = String.valueOf(e.getMostSpecificCause().getMessage());
            if (cause.contains("uq_committee_name_name")) {
                throw taken(n.name);
            }
            throw e;
        }
    }

    /**
     * Short code used in session numbers (PTCA 2026/014), derived from the
     * name: the initials of three or more words, otherwise the words joined;
     * a number is appended when another name of the institution has it.
     */
    private String uniqueCode(String name) {
        List<String> words = Arrays.stream(Normalizer.normalize(name, Normalizer.Form.NFD)
                        .replaceAll("\\p{M}", "").toUpperCase().split("[^A-Z0-9]+"))
                .filter(w -> !w.isEmpty()).toList();
        String base = words.size() >= 3
                ? String.join("", words.stream().map(w -> Character.isDigit(w.charAt(0)) ? w : w.substring(0, 1)).toList())
                : String.join("", words);
        base = base.isEmpty() ? "PTC" : base.substring(0, Math.min(base.length(), 10));
        String code = base;
        for (int n = 2; names.existsByCode(code); n++) {
            code = base + n;
        }
        return code;
    }
}
