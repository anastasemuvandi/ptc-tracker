package rw.gov.ptc.committee.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import rw.gov.ptc.committee.entity.ChairDelegation;

import java.util.UUID;

public interface ChairDelegationRepository extends JpaRepository<ChairDelegation, UUID> {
}
