package rw.gov.ptc.contract.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import rw.gov.ptc.contract.entity.FinancingAgency;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FinancingAgencyRepository extends JpaRepository<FinancingAgency, UUID> {

    List<FinancingAgency> findAllByOrderByCodeAsc();

    Optional<FinancingAgency> findByCode(String code);
}
