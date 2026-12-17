package rw.gov.ptc.request.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Table;
import rw.gov.ptc.common.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/** The signed minutes of the session that decided a request, sent to the requester with the decision. */
@Entity
@Table(name = "request_minutes")
public class RequestMinutes extends TenantEntity {

    @Column(columnDefinition = "uuid")
    public UUID requestId;
    @Column(columnDefinition = "uuid")
    public UUID decisionId;
    /** The DECISION message that sent it; null until then. */
    @Column(columnDefinition = "uuid")
    public UUID messageId;
    public String fileName;
    public String contentType;
    public long sizeBytes;
    public String sha256;
    @JsonIgnore
    @Basic(fetch = FetchType.LAZY)
    public byte[] content;
    @Column(columnDefinition = "uuid")
    public UUID uploadedBy;
    public Instant uploadedAt = Instant.now();
    /** When the officer declared it holds no bid documents, bidder submissions or prices. */
    public Instant declaredAt;
}
