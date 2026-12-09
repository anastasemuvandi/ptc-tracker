package rw.gov.ptc.institution.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.auth.api.AuthPrincipal;
import rw.gov.ptc.auth.api.IdentityAdmin;
import rw.gov.ptc.auth.api.InstitutionRole;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Rows;
import rw.gov.ptc.institution.dto.InviteRequest;
import rw.gov.ptc.institution.dto.ProfileUpdate;
import rw.gov.ptc.institution.dto.RequesterAccess;
import rw.gov.ptc.institution.entity.AppUser;
import rw.gov.ptc.institution.repository.AppUserRepository;
import rw.gov.ptc.institution.service.RequesterAccessService;
import rw.gov.ptc.security.Access;
import rw.gov.ptc.tenancy.TenantContext;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class UserController {

    private final AppUserRepository users;
    private final IdentityAdmin identity;
    private final Access access;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final RequesterAccessService requesters;

    public UserController(AppUserRepository users, IdentityAdmin identity, Access access, AuditService audit,
                          JdbcTemplate jdbc, RequesterAccessService requesters) {
        this.requesters = requesters;
        this.users = users;
        this.identity = identity;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /** The signed-in user: profile, institution roles and committee seats. */
    @GetMapping("/me")
    public Map<String, Object> me() {
        AuthPrincipal p = access.principal();
        AppUser u = users.findById(p.userId()).orElseThrow(() -> ApiException.notFound("User"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", u.id);
        out.put("email", u.email);
        out.put("fullName", u.fullName);
        out.put("locale", u.locale);
        out.put("institutionId", p.institutionId());
        out.put("roles", p.roles());
        out.put("mfaVerified", p.mfaVerified());
        out.put("isProcurementOfficer", u.isProcurementOfficer);
        out.put("financingAgency", u.financingAgency);
        out.put("committees", p.institutionId() == null ? List.of() : Rows.camel(jdbc.queryForList("""
                SELECT c.id AS committee_id, c.name, c.code, m.role, m.id AS membership_id, m.term_end
                  FROM committee_membership m JOIN committee c ON c.id = m.committee_id
                 WHERE m.user_id = ? AND m.status = 'ACTIVE' ORDER BY c.code
                """, p.userId())));
        if (p.institutionId() != null) {
            out.put("institution", Rows.camel(jdbc.queryForMap(
                    "SELECT name, abbreviation, default_currency FROM institution WHERE id = ?", p.institutionId())));
        }
        return out;
    }

    @PutMapping("/me")
    @Transactional
    public AppUser updateMe(@RequestBody ProfileUpdate req) {
        AppUser u = users.findById(access.userId()).orElseThrow(() -> ApiException.notFound("User"));
        var before = audit.snapshot(u);
        if (req.fullName() != null && !req.fullName().isBlank()) u.fullName = req.fullName().trim();
        if (req.phone() != null) u.phone = req.phone();
        if (req.locale() != null) {
            if (!Set.of("en", "rw", "fr").contains(req.locale())) {
                throw ApiException.badRequest("user.invalid_locale", "Unsupported language");
            }
            u.locale = req.locale();
        }
        users.save(u);
        audit.updated("app_user", u.id, before, u);
        return u;
    }

    /**
     * The institution's users, for the administrator, the CBM, read-only users and committee
     * members (procurement officers, membership). Project staff, who only send requests, see none.
     */
    @GetMapping("/users")
    public List<Map<String, Object>> list() {
        TenantContext.requireInstitution();
        if (!access.canReadAllCommittees() && access.principal().committees().isEmpty()) {
            throw ApiException.forbidden("forbidden", "You are not allowed to do this");
        }
        return Rows.camel(jdbc.queryForList("""
                SELECT u.id, u.email, u.full_name, u.job_title, u.office_holder_code, u.is_procurement_officer,
                       u.status, u.locale, u.requester_category, u.access_from, u.access_until, u.requester_position, u.financing_agency,
                       coalesce((SELECT array_agg(r.role ORDER BY r.role) FROM user_role r WHERE r.user_id = u.id), '{}') AS roles
                  FROM app_user u ORDER BY u.full_name
                """));
    }

    /**
     * Invites a user. The institution administrator grants any institution role
     * except REQUESTER; the people who send requests to the PTC (consultants and
     * acting PMs) are registered by the Chief Budget Manager alone, with the
     * REQUESTER role only, a position and an access period.
     */
    @PostMapping("/users")
    public Map<String, Object> invite(@RequestBody InviteRequest req) {
        Set<InstitutionRole> roles = req.roles() == null ? EnumSet.noneOf(InstitutionRole.class) : req.roles();
        if (roles.contains(InstitutionRole.REQUESTER)) {
            requireCbmForRequesters();
            // A consultant's account holds the REQUESTER role alone, no office, and is no procurement officer of files.
            if (!roles.equals(EnumSet.of(InstitutionRole.REQUESTER)) || req.procurementOfficer()
                    || (req.officeHolderCode() != null && !req.officeHolderCode().isBlank())) {
                throw ApiException.forbidden("user.cbm_requesters_only",
                        "The Chief Budget Manager may register requesters only");
            }
        } else if (!access.has(InstitutionRole.INSTITUTION_ADMIN)) {
            access.requireCbm();
            throw ApiException.forbidden("user.cbm_requesters_only", "The Chief Budget Manager may register requesters only");
        }
        if (roles.contains(InstitutionRole.PLATFORM_ADMIN)) {
            throw ApiException.forbidden("forbidden", "Cannot grant platform administration");
        }
        boolean requester = roles.contains(InstitutionRole.REQUESTER);
        if (requester) {
            requesters.validate(req.requesterCategory(), req.accessFrom(), req.accessUntil());
            requesters.checkPositionForAgency(requesters.position(req.requesterPosition()),
                    requesters.agency(req.requesterAgency()));
        }
        UUID id = identity.invite(new IdentityAdmin.Invitation(TenantContext.requireInstitution(), req.email(),
                req.fullName(), req.jobTitle(), req.officeHolderCode(), req.procurementOfficer(), req.locale(), roles),
                access.userId());
        if (requester) {
            requesters.apply(id, req.requesterCategory(), req.accessFrom(), req.accessUntil(), req.requesterPosition(),
                    req.requesterAgency());
        }
        return Map.of("id", id);
    }

    @PutMapping("/users/{id}")
    @Transactional
    public AppUser updateProfile(@PathVariable UUID id, @RequestBody ProfileUpdate req) {
        access.requireInstitutionAdmin();
        AppUser u = users.findById(id).orElseThrow(() -> ApiException.notFound("User"));
        var before = audit.snapshot(u);
        if (req.fullName() != null && !req.fullName().isBlank()) u.fullName = req.fullName().trim();
        if (req.jobTitle() != null) u.jobTitle = req.jobTitle();
        if (req.phone() != null) u.phone = req.phone();
        if (req.officeHolderCode() != null) u.officeHolderCode = req.officeHolderCode().isBlank() ? null : req.officeHolderCode();
        if (req.procurementOfficer() != null) u.isProcurementOfficer = req.procurementOfficer();
        users.save(u);
        audit.updated("app_user", u.id, before, u);
        return u;
    }

    @PutMapping("/users/{id}/roles")
    public ResponseEntity<Void> setRoles(@PathVariable UUID id, @RequestBody Set<InstitutionRole> roles) {
        access.requireInstitutionAdmin();
        if (roles.contains(InstitutionRole.CBM)) {
            Integer seats = jdbc.queryForObject(
                    "SELECT count(*) FROM committee_membership WHERE user_id = ? AND status = 'ACTIVE'", Integer.class, id);
            if (seats != null && seats > 0) {
                throw ApiException.rule("composition.cbm_is_member",
                        "The Chief Budget Manager cannot hold a committee seat. End the membership first.");
            }
        }
        requireSameInstitution(id);
        AppUser u = users.findById(id).orElseThrow();
        // Request access is the CBM's to give or end (POST/DELETE /users/{id}/requester).
        boolean isRequester = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM user_role WHERE user_id = ? AND role = 'REQUESTER')", Boolean.class, id);
        if (roles.contains(InstitutionRole.REQUESTER) != isRequester) {
            throw ApiException.forbidden("user.requesters_cbm_only",
                    "Only the Chief Budget Manager registers consultants who send requests");
        }
        identity.setInstitutionRoles(id, TenantContext.requireInstitution(), roles, access.userId());
        return ResponseEntity.noContent().build();
    }

    /** A consultant's access (short term from a start date to an end date, or long term), position and financing agency. */
    @PutMapping("/users/{id}/requester-access")
    public AppUser setRequesterAccess(@PathVariable UUID id, @RequestBody RequesterAccess req) {
        requireCbmForRequesters();
        return requesters.apply(id, req.category(), req.accessFrom(), req.accessUntil(), req.position(), req.financingAgency());
    }

    /** Gives an existing account request access over a period, with a position (adds the REQUESTER role). */
    @PostMapping("/users/{id}/requester")
    public AppUser grantRequester(@PathVariable UUID id, @RequestBody RequesterAccess req) {
        requireCbmForRequesters();
        return requesters.grant(id, req.category(), req.accessFrom(), req.accessUntil(), req.position(), req.financingAgency(),
                access.userId());
    }

    /** Ends request access now: the REQUESTER role goes, or the account if it had no other role or seat. */
    @DeleteMapping("/users/{id}/requester")
    public ResponseEntity<Void> endRequester(@PathVariable UUID id) {
        requireCbmForRequesters();
        requesters.end(id, access.userId());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/users/{id}/status")
    public ResponseEntity<Void> setStatus(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        access.requireInstitutionAdmin();
        requireSameInstitution(id);
        identity.setStatus(id, body.get("status"), access.userId());
        return ResponseEntity.noContent().build();
    }

    /** The administrator for anyone; the CBM for the requesters they may register (REQUESTER role alone). */
    @PostMapping("/users/{id}/resend-invitation")
    public ResponseEntity<Void> resend(@PathVariable UUID id) {
        requireSameInstitution(id);
        if (!access.has(InstitutionRole.INSTITUTION_ADMIN)) {
            access.requireCbm();
            List<String> roles = jdbc.queryForList("SELECT role FROM user_role WHERE user_id = ?", String.class, id);
            if (!roles.equals(List.of(InstitutionRole.REQUESTER.name()))) {
                throw ApiException.forbidden("user.cbm_requesters_only", "The Chief Budget Manager may register requesters only");
            }
        }
        identity.resendInvitation(id, access.userId());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/users/{id}/reset-mfa")
    public ResponseEntity<Void> resetMfa(@PathVariable UUID id) {
        access.requireInstitutionAdmin();
        requireSameInstitution(id);
        identity.resetMfa(id, access.userId());
        return ResponseEntity.noContent().build();
    }

    /** Consultants who send requests to the PTC are registered by the Chief Budget Manager alone. */
    private void requireCbmForRequesters() {
        if (!access.has(InstitutionRole.CBM)) {
            throw ApiException.forbidden("user.requesters_cbm_only",
                    "Only the Chief Budget Manager registers consultants who send requests");
        }
    }

    /** RLS hides other institutions' users, so absence means "not yours". */
    private void requireSameInstitution(UUID userId) {
        users.findById(userId).filter(u -> TenantContext.requireInstitution().equals(u.institutionId))
                .orElseThrow(() -> ApiException.notFound("User"));
    }
}
