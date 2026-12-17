package rw.gov.ptc.committee.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import rw.gov.ptc.common.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * A committee name the CBM keeps in Settings. Each committee is created from a
 * name for one period; committees sharing a name are told apart by their period.
 */
@Entity
@Table(name = "committee_name")
public class CommitteeName extends TenantEntity {

    public String name;
    /** Short code in session numbers (PTCA 2026/014), derived from the name and kept on renaming. */
    public String code;
    @Column(columnDefinition = "uuid")
    public UUID createdBy;
    public Instant createdAt = Instant.now();
    @Version
    public Long version;
}
