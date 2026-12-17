package rw.gov.ptc.committee.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import rw.gov.ptc.committee.entity.CommitteeName;

import java.util.List;
import java.util.UUID;

public interface CommitteeNameRepository extends JpaRepository<CommitteeName, UUID> {

    List<CommitteeName> findAllByOrderByNameAsc();

    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, UUID id);

    boolean existsByCode(String code);
}
