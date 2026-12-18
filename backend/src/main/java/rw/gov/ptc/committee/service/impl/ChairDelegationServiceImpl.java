package rw.gov.ptc.committee.service.impl;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.auth.api.AuthPrincipal;
import rw.gov.ptc.auth.api.CommitteeRole;
import rw.gov.ptc.committee.dto.DelegationRequest;
import rw.gov.ptc.committee.entity.ChairDelegation;
import rw.gov.ptc.committee.repository.ChairDelegationRepository;
import rw.gov.ptc.committee.service.ChairDelegationService;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Rows;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.notification.service.NotificationService;
import rw.gov.ptc.security.Access;

import java.sql.Date;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ChairDelegationServiceImpl implements ChairDelegationService {

    private final ChairDelegationRepository delegations;
    private final JdbcTemplate jdbc;
    private final Access access;
    private final AuditService audit;
    private final NotificationService notifications;
    private final jakarta.persistence.EntityManager entityManager;

    public ChairDelegationServiceImpl(ChairDelegationRepository delegations, JdbcTemplate jdbc, Access access,
                                      AuditService audit, NotificationService notifications,
                                      jakarta.persistence.EntityManager entityManager) {
        this.entityManager = entityManager;
        this.delegations = delegations;
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.notifications = notifications;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(UUID committeeId) {
        access.requireCanRead(committeeId);
        return Rows.camel(jdbc.queryForList("""
                SELECT d.id, d.delegate_user_id, u.full_name AS delegate_name, d.delegate_role, d.starts_on, d.ends_on,
                       d.reason, g.full_name AS granted_by_name, d.granted_at, d.revoked_at,
                       CASE WHEN d.revoked_at IS NOT NULL THEN 'REVOKED'
                            WHEN d.ends_on IS NOT NULL AND d.ends_on < ? THEN 'ENDED'
                            WHEN d.starts_on > ? THEN 'UPCOMING'
                            ELSE 'ACTIVE' END AS state
                  FROM chair_delegation d
                  JOIN app_user u ON u.id = d.delegate_user_id
                  JOIN app_user g ON g.id = d.granted_by
                 WHERE d.committee_id = ?
                 ORDER BY (d.revoked_at IS NULL AND coalesce(d.ends_on, 'infinity'::date) >= ?) DESC, d.starts_on DESC
                """, today(), today(), committeeId, today()));
    }

    @Override
    @Transactional
    public ChairDelegation grant(UUID committeeId, DelegationRequest req) {
        requireChairperson(committeeId);
        // No last day: the delegation runs until the Chairperson takes it back.
        if (req == null || req.delegateUserId() == null || req.startsOn() == null) {
            throw ApiException.badRequest("delegation.invalid", "Choose the officer and the first day");
        }
        if (req.endsOn() != null && req.endsOn().isBefore(req.startsOn())) {
            throw ApiException.badRequest("delegation.invalid_range", "The last day must not be before the first");
        }
        if (req.startsOn().isBefore(Time.today())) {
            throw ApiException.rule("delegation.past", "A delegation cannot start in the past");
        }
        String role = jdbc.queryForList("""
                SELECT role FROM committee_membership
                 WHERE committee_id = ? AND user_id = ? AND status = 'ACTIVE' AND role IN ('VICE_CHAIRPERSON', 'SECRETARY')
                """, String.class, committeeId, req.delegateUserId()).stream().findFirst()
                .orElseThrow(() -> ApiException.rule("delegation.invalid_delegate",
                        "Delegate to the committee's Vice-Chairperson or Secretary"));
        // One delegate at a time: periods never overlap.
        List<Map<String, Object>> clash = jdbc.queryForList("""
                SELECT u.full_name, d.starts_on, d.ends_on FROM chair_delegation d JOIN app_user u ON u.id = d.delegate_user_id
                 WHERE d.committee_id = ? AND d.revoked_at IS NULL
                   AND d.starts_on <= coalesce(?, 'infinity'::date) AND coalesce(d.ends_on, 'infinity'::date) >= ?
                 ORDER BY d.starts_on LIMIT 1
                """, committeeId, req.endsOn() == null ? null : Date.valueOf(req.endsOn()), Date.valueOf(req.startsOn()));
        if (!clash.isEmpty()) {
            Map<String, Object> c = clash.get(0);
            if (c.get("ends_on") == null) {
                throw ApiException.rule("delegation.overlap_open", "Another delegation runs until it is taken back",
                        Map.of("name", c.get("full_name"), "from", c.get("starts_on").toString()));
            }
            throw ApiException.rule("delegation.overlap", "Another delegation covers some of these days",
                    Map.of("name", c.get("full_name"), "from", c.get("starts_on").toString(), "to", c.get("ends_on").toString()));
        }
        ChairDelegation d = new ChairDelegation();
        d.committeeId = committeeId;
        d.delegateUserId = req.delegateUserId();
        d.delegateRole = role;
        d.startsOn = req.startsOn();
        d.endsOn = req.endsOn();
        d.reason = req.reason() == null || req.reason().isBlank() ? null : req.reason().trim();
        d.grantedBy = access.userId();
        delegations.saveAndFlush(d);
        audit.record("DELEGATE", "chair_delegation", d.id, null, d);
        notifications.notify(d.delegateUserId, d.endsOn == null ? "CHAIR_DELEGATED_OPEN" : "CHAIR_DELEGATED",
                d.endsOn == null ? List.of(committeeName(committeeId), d.startsOn.toString())
                        : List.of(committeeName(committeeId), d.startsOn.toString(), d.endsOn.toString()), "/committees/" + committeeId,
                "chair_delegation", d.id, "CHAIR_DELEGATED:" + d.id);
        return d;
    }

    @Override
    @Transactional
    public ChairDelegation revoke(UUID committeeId, UUID delegationId) {
        requireChairperson(committeeId);
        ChairDelegation d = delegations.findById(delegationId).filter(x -> x.committeeId.equals(committeeId))
                .orElseThrow(() -> ApiException.notFound("Delegation"));
        if (d.revokedAt != null || (d.endsOn != null && d.endsOn.isBefore(Time.today()))) {
            throw ApiException.conflict("delegation.ended", "This delegation has already ended");
        }
        var before = audit.snapshot(d);
        // Only the revocation columns may change (see V39's grants): the entity is not written back.
        entityManager.detach(d);
        d.revokedAt = Instant.now();
        d.revokedBy = access.userId();
        jdbc.update("UPDATE chair_delegation SET revoked_at = ?, revoked_by = ?, version = version + 1 WHERE id = ?",
                java.sql.Timestamp.from(d.revokedAt), d.revokedBy, d.id);
        audit.record("REVOKE", "chair_delegation", d.id, before, d);
        notifications.notify(d.delegateUserId, "CHAIR_DELEGATION_REVOKED", List.of(committeeName(committeeId)),
                "/committees/" + committeeId, "chair_delegation", d.id, "CHAIR_DELEGATION_REVOKED:" + d.id);
        return d;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> myRights() {
        AuthPrincipal p = access.principal();
        List<Map<String, Object>> out = new ArrayList<>();
        for (AuthPrincipal.CommitteeGrant g : p.committees()) {
            if (!g.role().isOfficer()) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("committeeId", g.committeeId());
            m.put("role", g.role());
            m.put("actsAsChair", access.actsAsChair(g.committeeId()));
            m.put("secretarial", access.doesSecretarialWork(g.committeeId()));
            m.put("delegation", jdbc.queryForList("""
                    SELECT starts_on, ends_on FROM chair_delegation
                     WHERE committee_id = ? AND delegate_user_id = ? AND revoked_at IS NULL AND starts_on <= ?
                       AND (ends_on IS NULL OR ends_on >= ?)
                    """, g.committeeId(), p.userId(), today(), today()).stream().findFirst().map(Rows::camel).orElse(null));
            out.add(m);
        }
        return out;
    }

    /**
     * Only the seated Chairperson hands over, or takes back, their officer work. Delegating never takes it from them:
     * the Chairperson keeps every officer act while a delegation runs.
     */
    private void requireChairperson(UUID committeeId) {
        if (access.committeeRole(committeeId).filter(r -> r == CommitteeRole.CHAIRPERSON).isEmpty()) {
            throw ApiException.forbidden("committee.chairperson_required", "Only the Chairperson may do this");
        }
    }

    private String committeeName(UUID committeeId) {
        return jdbc.queryForObject("SELECT name FROM committee WHERE id = ?", String.class, committeeId);
    }

    private static Date today() {
        return Date.valueOf(Time.today());
    }
}
