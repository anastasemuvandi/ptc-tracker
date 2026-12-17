package rw.gov.ptc.committee.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import rw.gov.ptc.committee.entity.Committee;
import rw.gov.ptc.committee.enums.CommitteeStatus;

import java.util.List;
import java.util.UUID;

public interface CommitteeRepository extends JpaRepository<Committee, UUID> {

    List<Committee> findAllByOrderByNameAsc();

    long countByStatus(CommitteeStatus status);

    /** Every committee created from a name (its periods), oldest first. */
    List<Committee> findByNameIdOrderByCreatedAtAsc(UUID nameId);

    List<Committee> findByStatus(CommitteeStatus status);

    long countByNameId(UUID nameId);
}
