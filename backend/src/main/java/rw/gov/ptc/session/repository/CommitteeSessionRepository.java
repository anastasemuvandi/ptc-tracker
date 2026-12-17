package rw.gov.ptc.session.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import rw.gov.ptc.session.entity.CommitteeSession;

import rw.gov.ptc.session.enums.SessionStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface CommitteeSessionRepository extends JpaRepository<CommitteeSession, UUID> {

    List<CommitteeSession> findByCommitteeIdOrderByScheduledAtDesc(UUID committeeId);

    /** Planned sessions whose start has come and whose members are not yet presumed present. */
    List<CommitteeSession> findByStatusAndAttendancePresumedAtIsNullAndScheduledAtLessThanEqual(SessionStatus status, Instant now);
}
