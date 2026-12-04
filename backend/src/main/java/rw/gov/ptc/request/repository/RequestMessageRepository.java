package rw.gov.ptc.request.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import rw.gov.ptc.request.entity.RequestMessage;

import java.util.Optional;
import java.util.UUID;

public interface RequestMessageRepository extends JpaRepository<RequestMessage, UUID> {

    /** The latest message (UUIDv7 keys follow creation order). */
    Optional<RequestMessage> findFirstByRequestIdOrderByCreatedAtDescIdDesc(UUID requestId);
}
