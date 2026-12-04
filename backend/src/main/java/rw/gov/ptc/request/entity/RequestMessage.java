package rw.gov.ptc.request.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import rw.gov.ptc.common.TenantEntity;
import rw.gov.ptc.request.enums.RequestMessageKind;

import java.time.Instant;
import java.util.UUID;

/** One message between the committee's officers and the requester about a request's file. Never edited. */
@Entity
@Table(name = "request_message")
public class RequestMessage extends TenantEntity {

    @Column(columnDefinition = "uuid")
    public UUID requestId;
    @Column(columnDefinition = "uuid")
    public UUID fileId;
    @Enumerated(EnumType.STRING)
    public RequestMessageKind kind;
    public String message;
    @Column(columnDefinition = "uuid")
    public UUID decisionId;
    @Column(columnDefinition = "uuid")
    public UUID authorId;
    public Instant createdAt = Instant.now();
}
