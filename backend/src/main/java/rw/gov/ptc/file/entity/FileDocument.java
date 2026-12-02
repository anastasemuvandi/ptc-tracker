package rw.gov.ptc.file.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Table;
import rw.gov.ptc.common.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/** A review document of a file (ToR, specifications, draft tender document), declared free of bid content. */
@Entity
@Table(name = "file_document")
public class FileDocument extends TenantEntity {

    @Column(columnDefinition = "uuid")
    public UUID fileId;
    public String fileName;
    public String contentType;
    public long sizeBytes;
    public String sha256;
    @JsonIgnore
    @Basic(fetch = FetchType.LAZY)
    public byte[] content;
    public Instant declaredAt;
    @Column(columnDefinition = "uuid")
    public UUID uploadedBy;
    public Instant uploadedAt = Instant.now();
}
