package rw.gov.ptc.institution.service.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.auth.api.IdentityAdmin;
import rw.gov.ptc.auth.api.InstitutionRole;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Enums;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.institution.entity.AppUser;
import rw.gov.ptc.institution.enums.RequesterCategory;
import rw.gov.ptc.institution.enums.RequesterPosition;
import rw.gov.ptc.institution.enums.UserStatus;
import rw.gov.ptc.institution.repository.AppUserRepository;
import rw.gov.ptc.institution.service.RequesterAccessService;
import rw.gov.ptc.security.Access;
import rw.gov.ptc.tenancy.TenantContext;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class RequesterAccessServiceImpl implements RequesterAccessService {

    private static final Logger log = LoggerFactory.getLogger(RequesterAccessServiceImpl.class);

    private final AppUserRepository users;
    private final IdentityAdmin identity;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Access access;

    /** The positions an employee holds under an agency run by employees. */
    private static final Set<RequesterPosition> EMPLOYEE_POSITIONS =
            EnumSet.of(RequesterPosition.PROCUREMENT_OFFICER, RequesterPosition.PROCUREMENT_SPECIALIST);

    public RequesterAccessServiceImpl(AppUserRepository users, IdentityAdmin identity, AuditService audit, JdbcTemplate jdbc,
                                      PlatformTransactionManager txManager, Access access) {
        this.access = access;
        this.tx = new TransactionTemplate(txManager);
        this.users = users;
        this.identity = identity;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @Override
    public void validate(String category, LocalDate accessFrom, LocalDate accessUntil) {
        RequesterCategory c = Enums.parse(RequesterCategory.class, category);
        if (c == null) {
            throw ApiException.badRequest("user.requester_category_required", "Choose short-term or long-term access");
        }
        if (c == RequesterCategory.SHORT_TERM) {
            if (accessUntil == null) {
                throw ApiException.badRequest("user.access_until_required", "Short-term access needs an end date");
            }
            if (accessUntil.isBefore(Time.today())) {
                throw ApiException.rule("user.access_until_past", "The end of access cannot be in the past");
            }
            LocalDate from = accessFrom == null ? Time.today() : accessFrom;
            if (accessUntil.isBefore(from)) {
                throw ApiException.rule("user.access_until_before_from", "Access cannot end before it starts");
            }
        }
    }

    @Override
    public RequesterPosition position(String position) {
        RequesterPosition p = Enums.parse(RequesterPosition.class, position);
        if (p == null) {
            throw ApiException.badRequest("user.requester_position_required",
                    "Choose the position: Project Manager, Procurement Specialist, Procurement Officer or acting PM");
        }
        return p;
    }

    @Override
    public String agency(String code) {
        if (code == null || code.isBlank()) {
            throw ApiException.badRequest("user.requester_agency_required", "Choose the consultant's financing agency");
        }
        return jdbc.queryForList("SELECT code FROM financing_agency WHERE code = ? AND active", String.class,
                code.trim().toUpperCase()).stream().findFirst()
                .orElseThrow(() -> ApiException.badRequest("contract.invalid_financing_agency",
                        "Choose one of the financing agencies registered by the CBM"));
    }

    @Override
    public void checkPositionForAgency(RequesterPosition position, String agency) {
        if (position == null || agency == null || EMPLOYEE_POSITIONS.contains(position)) {
            return;
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM financing_agency WHERE code = ? AND employees_only)", Boolean.class, agency))) {
            throw ApiException.badRequest("user.position_not_for_agency",
                    "This agency's projects are run by employees: choose Procurement Officer or Procurement Specialist");
        }
    }

    @Override
    @Transactional
    public AppUser apply(UUID userId, String category, LocalDate accessFrom, LocalDate accessUntil, String position,
                         String agency) {
        validate(category, accessFrom, accessUntil);
        AppUser u = find(userId);
        var before = audit.snapshot(u);
        if (position != null) {
            u.requesterPosition = position(position);
        }
        if (agency != null && !agency.trim().equalsIgnoreCase(String.valueOf(u.financingAgency))) {
            u.financingAgency = agency(agency);
        }
        checkPositionForAgency(u.requesterPosition, u.financingAgency);
        u.requesterCategory = Enums.parse(RequesterCategory.class, category);
        u.accessFrom = accessFrom == null ? Time.today() : accessFrom;
        u.accessUntil = u.requesterCategory == RequesterCategory.SHORT_TERM ? accessUntil : null;
        users.saveAndFlush(u);
        audit.updated("app_user", u.id, before, u);
        return u;
    }

    @Override
    public AppUser grant(UUID userId, String category, LocalDate accessFrom, LocalDate accessUntil, String position,
                         String agency, UUID actor) {
        AppUser existing = find(userId);
        if (position == null && existing.requesterPosition == null) {
            position(null);
        }
        if (agency == null && existing.financingAgency == null) {
            agency(null);
        }
        // Roles and status change through the auth module after the access itself is committed.
        AppUser u = tx.execute(t -> apply(userId, category, accessFrom, accessUntil, position, agency));
        Set<InstitutionRole> roles = roles(userId);
        if (roles.add(InstitutionRole.REQUESTER)) {
            identity.setInstitutionRoles(userId, TenantContext.requireInstitution(), roles, actor);
        }
        if (u.status == UserStatus.DISABLED) {
            if (roles.size() > 1 || seated(userId)) {
                throw ApiException.rule("user.disabled", "This account is disabled; the institution administrator must reactivate it");
            }
            identity.setStatus(userId, "ACTIVE", actor);
        }
        return find(userId);
    }

    @Override
    public AppUser requireActiveConsultant() {
        access.requireAny(InstitutionRole.REQUESTER);
        AppUser me = find(access.userId());
        if (me.accessFrom != null && me.accessFrom.isAfter(Time.today())) {
            throw ApiException.forbidden("request.access_not_started", "Your access as a requester has not started yet");
        }
        if (me.accessUntil != null && me.accessUntil.isBefore(Time.today())) {
            throw ApiException.forbidden("request.access_ended", "Your access as a requester has ended");
        }
        return me;
    }

    @Override
    public void end(UUID userId, UUID actor) {
        find(userId);
        Set<InstitutionRole> roles = roles(userId);
        if (!roles.remove(InstitutionRole.REQUESTER)) {
            throw ApiException.rule("user.not_requester", "This person has no request access");
        }
        identity.setInstitutionRoles(userId, TenantContext.requireInstitution(), roles, actor);
        if (roles.isEmpty() && !seated(userId)) {
            identity.setStatus(userId, "DISABLED", actor);
        }
    }

    @Override
    public void offboardExpiredEverywhere() {
        for (UUID institution : jdbc.queryForList("SELECT * FROM app_active_institution_ids()", UUID.class)) {
            try {
                TenantContext.runAs(new TenantContext.Scope(institution, null, false), () -> offboardExpired(Time.today()));
            } catch (RuntimeException e) {
                log.error("Requester offboarding failed for institution {}", institution, e);
            }
        }
    }

    @Override
    public int offboardExpired(LocalDate today) {
        List<UUID> expired = jdbc.queryForList("""
                SELECT u.id FROM app_user u
                 WHERE u.access_until < ? AND u.status IN ('ACTIVE', 'INVITED', 'LOCKED')
                   AND EXISTS (SELECT 1 FROM user_role r WHERE r.user_id = u.id AND r.role = 'REQUESTER')
                """, UUID.class, today);
        for (UUID id : expired) {
            end(id, null);
        }
        return expired.size();
    }

    private AppUser find(UUID userId) {
        return users.findById(userId).filter(x -> TenantContext.requireInstitution().equals(x.institutionId))
                .orElseThrow(() -> ApiException.notFound("User"));
    }

    private Set<InstitutionRole> roles(UUID userId) {
        Set<InstitutionRole> roles = EnumSet.noneOf(InstitutionRole.class);
        jdbc.queryForList("SELECT role FROM user_role WHERE user_id = ?", String.class, userId)
                .forEach(r -> roles.add(InstitutionRole.valueOf(r)));
        return roles;
    }

    private boolean seated(UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM committee_membership WHERE user_id = ? AND status = 'ACTIVE')", Boolean.class, userId));
    }
}
