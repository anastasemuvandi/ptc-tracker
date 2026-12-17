package rw.gov.ptc.request.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import rw.gov.ptc.request.entity.RequestMinutes;

import java.util.Optional;
import java.util.UUID;

public interface RequestMinutesRepository extends JpaRepository<RequestMinutes, UUID> {

    /** The copy attached but not sent yet (at most one per request). */
    Optional<RequestMinutes> findByRequestIdAndMessageIdIsNull(UUID requestId);
}
