package rw.gov.ptc.contract.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import rw.gov.ptc.common.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/** An agency financing contracts, registered by the CBM. Contracts keep its code. */
@Entity
@Table(name = "financing_agency")
public class FinancingAgency extends TenantEntity {

    /** Short upper-case code, e.g. AFD; never changes once registered. */
    public String code;
    public String name;
    /** Inactive agencies stay on their contracts but cannot be chosen for new ones. */
    public boolean active = true;
    /**
     * Projects run by the institution's own staff (e.g. Government of Rwanda): the people registered under it
     * are employees, as Procurement Officer or Procurement Specialist only, not consultants.
     */
    public boolean employeesOnly;
    @Column(columnDefinition = "uuid")
    public UUID createdBy;
    public Instant createdAt = Instant.now();
    @Version
    public Long version;
}
