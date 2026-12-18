package rw.gov.ptc.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import rw.gov.ptc.auth.api.AuthPrincipal;
import rw.gov.ptc.auth.api.CommitteeRole;
import rw.gov.ptc.auth.api.InstitutionRole;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Time;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Authorisation helpers over the verified token claims. Tenant isolation is
 * handled by RLS; these checks decide what a user may do inside their
 * institution.
 */
@Component
public class Access {

    private final JdbcTemplate jdbc;

    public Access(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public AuthPrincipal principal() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthPrincipal p)) {
            throw ApiException.unauthorized("auth.no_session", "Not signed in");
        }
        return p;
    }

    public UUID userId() {
        return principal().userId();
    }

    public boolean has(InstitutionRole role) {
        return principal().has(role);
    }

    public void requireAny(InstitutionRole... roles) {
        AuthPrincipal p = principal();
        if (Arrays.stream(roles).noneMatch(p::has)) {
            throw ApiException.forbidden("forbidden", "You are not allowed to do this");
        }
    }

    public Optional<CommitteeRole> committeeRole(UUID committeeId) {
        return principal().committeeRole(committeeId);
    }

    /** Chairperson, Vice-Chairperson or Secretary of this committee: officer views (reads), not officer acts. */
    public CommitteeRole requireOfficer(UUID committeeId) {
        return committeeRole(committeeId).filter(CommitteeRole::isOfficer)
                .orElseThrow(() -> ApiException.forbidden("committee.officer_required",
                        "Only the Chairperson, Vice-Chairperson or Secretary may do this"));
    }

    /**
     * Whether the signed-in user does the committee's officer work today: the Chairperson; the Vice-Chairperson or
     * Secretary the Chairperson delegated to for today; with no Chairperson seated, the Vice-Chairperson, and with
     * neither, the Secretary.
     */
    public boolean actsAsChair(UUID committeeId) {
        CommitteeRole role = committeeRole(committeeId).orElse(null);
        // A delegation never takes the work from the Chairperson.
        if (role == CommitteeRole.CHAIRPERSON) {
            return true;
        }
        if (role != CommitteeRole.VICE_CHAIRPERSON && role != CommitteeRole.SECRETARY) {
            return false;
        }
        var today = java.sql.Date.valueOf(Time.today());
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM chair_delegation WHERE committee_id = ? AND delegate_user_id = ?
                                  AND revoked_at IS NULL AND starts_on <= ? AND (ends_on IS NULL OR ends_on >= ?))
                """, Boolean.class, committeeId, userId(), today, today))) {
            return true;
        }
        List<String> seated = jdbc.queryForList("""
                SELECT role FROM committee_membership
                 WHERE committee_id = ? AND status = 'ACTIVE' AND role IN ('CHAIRPERSON', 'VICE_CHAIRPERSON')
                """, String.class, committeeId);
        if (seated.contains("CHAIRPERSON")) {
            return false;
        }
        return role == CommitteeRole.VICE_CHAIRPERSON || !seated.contains("VICE_CHAIRPERSON");
    }

    /** Secretarial work (attendance, agenda, activities, minutes): the Secretary always, or whoever acts as Chair. */
    public boolean doesSecretarialWork(UUID committeeId) {
        return committeeRole(committeeId).filter(r -> r == CommitteeRole.SECRETARY).isPresent() || actsAsChair(committeeId);
    }

    /** Officer acts: the Chairperson, or the Vice-Chairperson or Secretary acting for them (see {@link #actsAsChair}). */
    public void requireActingChair(UUID committeeId) {
        if (!actsAsChair(committeeId)) {
            throw ApiException.forbidden("committee.acting_chair_required",
                    "Only the Chairperson, or the officer the Chairperson delegated to, may do this");
        }
    }

    /** Attendance, agenda, activities and minutes: the Secretary, or whoever acts as Chair. */
    public void requireSecretarial(UUID committeeId) {
        if (!doesSecretarialWork(committeeId)) {
            throw ApiException.forbidden("committee.secretarial_required",
                    "Only the Chairperson, the Secretary or the officer acting as Chairperson may do this");
        }
    }

    public CommitteeRole requireMember(UUID committeeId) {
        return committeeRole(committeeId).orElseThrow(() -> ApiException.forbidden("committee.member_required",
                "Only members of this committee may do this"));
    }

    /** Members of the committee, the CBM, institution admins and read-only auditors. */
    public void requireCanRead(UUID committeeId) {
        AuthPrincipal p = principal();
        if (p.committeeRole(committeeId).isPresent() || p.has(InstitutionRole.CBM)
                || p.has(InstitutionRole.INSTITUTION_ADMIN) || p.has(InstitutionRole.READ_ONLY)) {
            return;
        }
        throw ApiException.forbidden("committee.no_access", "You do not have access to this committee");
    }

    public boolean canReadAllCommittees() {
        AuthPrincipal p = principal();
        return p.has(InstitutionRole.CBM) || p.has(InstitutionRole.INSTITUTION_ADMIN) || p.has(InstitutionRole.READ_ONLY);
    }

    /** Chairperson, Vice-Chairperson or Secretary of at least one committee. */
    public boolean isOfficerAnywhere() {
        return principal().committees().stream().anyMatch(g -> g.role().isOfficer());
    }

    public void requireCbm() {
        requireAny(InstitutionRole.CBM);
    }

    public void requireInstitutionAdmin() {
        requireAny(InstitutionRole.INSTITUTION_ADMIN);
    }
}
