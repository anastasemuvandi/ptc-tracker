package rw.gov.ptc.contract.service.impl;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Rows;
import rw.gov.ptc.contract.dto.FinancingAgencyRequest;
import rw.gov.ptc.contract.entity.FinancingAgency;
import rw.gov.ptc.contract.repository.FinancingAgencyRepository;
import rw.gov.ptc.contract.service.FinancingAgencyService;
import rw.gov.ptc.security.Access;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class FinancingAgencyServiceImpl implements FinancingAgencyService {

    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9_-]{0,19}");

    private final FinancingAgencyRepository agencies;
    private final AuditService audit;
    private final Access access;
    private final JdbcTemplate jdbc;

    public FinancingAgencyServiceImpl(FinancingAgencyRepository agencies, AuditService audit, Access access, JdbcTemplate jdbc) {
        this.agencies = agencies;
        this.audit = audit;
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public List<Map<String, Object>> list() {
        return Rows.camel(jdbc.queryForList("""
                SELECT a.id, a.code, a.name, a.active, a.employees_only, a.version,
                       (SELECT count(*) FROM contract c WHERE c.financing_agency = a.code) AS contract_count
                  FROM financing_agency a ORDER BY a.code
                """));
    }

    @Override
    @Transactional
    public FinancingAgency create(FinancingAgencyRequest req) {
        access.requireCbm();
        String code = req.code() == null ? "" : req.code().trim().toUpperCase();
        if (!CODE.matcher(code).matches()) {
            throw ApiException.badRequest("financing_agency.invalid_code",
                    "Give a short code: letters, digits, - or _, at most 20 characters");
        }
        String name = requireName(req.name());
        if (agencies.findByCode(code).isPresent()) {
            throw ApiException.conflict("financing_agency.duplicate", "This financing agency is already registered");
        }
        FinancingAgency a = new FinancingAgency();
        a.code = code;
        a.name = name;
        a.employeesOnly = Boolean.TRUE.equals(req.employeesOnly());
        a.createdBy = access.userId();
        agencies.saveAndFlush(a);
        audit.created("financing_agency", a.id, a);
        return a;
    }

    @Override
    @Transactional
    public FinancingAgency update(UUID id, FinancingAgencyRequest req) {
        access.requireCbm();
        FinancingAgency a = agencies.findById(id).orElseThrow(() -> ApiException.notFound("Financing agency"));
        if (req.version() != null && !req.version().equals(a.version)) {
            throw ApiException.conflict("concurrent_modification", "Reload and try again");
        }
        if (req.code() != null && !req.code().trim().equalsIgnoreCase(a.code)) {
            throw ApiException.rule("financing_agency.code_fixed", "The code of a registered agency cannot change");
        }
        var before = audit.snapshot(a);
        if (req.name() != null) a.name = requireName(req.name());
        if (req.active() != null) a.active = req.active();
        if (req.employeesOnly() != null && req.employeesOnly() != a.employeesOnly) {
            // People already registered under it must hold a position the change still allows.
            if (req.employeesOnly() && Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM app_user WHERE financing_agency = ?
                                      AND requester_position NOT IN ('PROCUREMENT_OFFICER', 'PROCUREMENT_SPECIALIST'))
                    """, Boolean.class, a.code))) {
                throw ApiException.rule("financing_agency.has_consultants",
                        "Some people registered under this agency hold a consultant position; change it first");
            }
            a.employeesOnly = req.employeesOnly();
        }
        agencies.saveAndFlush(a);
        audit.updated("financing_agency", a.id, before, a);
        return a;
    }

    @Override
    public FinancingAgency requireActive(String code) {
        if (code == null || code.isBlank()) {
            throw ApiException.badRequest("contract.financing_agency_required", "Choose the financing agency");
        }
        return agencies.findByCode(code.trim().toUpperCase()).filter(a -> a.active)
                .orElseThrow(() -> ApiException.badRequest("contract.invalid_financing_agency",
                        "Choose one of the financing agencies registered by the CBM"));
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank()) {
            throw ApiException.badRequest("financing_agency.name_required", "Give the agency's name");
        }
        return name.trim();
    }
}
