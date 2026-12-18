package rw.gov.ptc.file.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import rw.gov.ptc.common.TenantEntity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Change of a file's target date, with reason. */
@Entity
@Table(name = "file_target_change")
public class FileTargetChange extends TenantEntity {

    @Column(columnDefinition = "uuid")
    public UUID fileId;
    public LocalDate fromDate;
    public LocalDate toDate;
    public String reason;
    @Column(columnDefinition = "uuid")
    public UUID changedBy;
    public Instant changedAt = Instant.now();
}
