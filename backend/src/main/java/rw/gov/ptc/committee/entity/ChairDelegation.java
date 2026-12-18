package rw.gov.ptc.committee.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import rw.gov.ptc.common.TenantEntity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The Chairperson's officer work handed to the Vice-Chairperson or the Secretary from {@code startsOn} to
 * {@code endsOn} (Kigali dates, inclusive), or with no {@code endsOn} until revoked. The Chairperson keeps every
 * officer act meanwhile. Never deleted; revocation ends it.
 */
@Entity
@Table(name = "chair_delegation")
public class ChairDelegation extends TenantEntity {

    @Column(columnDefinition = "uuid")
    public UUID committeeId;
    @Column(columnDefinition = "uuid")
    public UUID delegateUserId;
    /** VICE_CHAIRPERSON or SECRETARY, the delegate's seat when the delegation was granted. */
    public String delegateRole;
    public LocalDate startsOn;
    public LocalDate endsOn;
    public String reason;
    @Column(columnDefinition = "uuid")
    public UUID grantedBy;
    public Instant grantedAt = Instant.now();
    @Column(columnDefinition = "uuid")
    public UUID revokedBy;
    public Instant revokedAt;
    @Version
    public Long version;
}
