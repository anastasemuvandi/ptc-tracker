package rw.gov.ptc.committee.service;

import rw.gov.ptc.committee.component.CompositionRules;
import rw.gov.ptc.committee.dto.AppointMany;
import rw.gov.ptc.committee.dto.Appointment;
import rw.gov.ptc.committee.dto.ChangeRole;
import rw.gov.ptc.committee.dto.CreateCommittee;
import rw.gov.ptc.committee.dto.Replacement;
import rw.gov.ptc.committee.dto.UpdateCommittee;
import rw.gov.ptc.committee.entity.Committee;
import rw.gov.ptc.committee.entity.CommitteePeriod;
import rw.gov.ptc.committee.entity.Membership;
import rw.gov.ptc.committee.entity.MembershipReplacement;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Committee constitution by the Chief Budget Manager. */
public interface CommitteeService {

    Committee get(UUID id);

    Committee create(CreateCommittee req);

    Committee update(UUID id, UpdateCommittee req);

    /** The latest period: the one running now, or the last one if it has lapsed. */
    Optional<CommitteePeriod> currentPeriod(UUID committeeId);

    List<CommitteePeriod> periods(UUID committeeId);

    /**
     * Ends every active committee whose period has run its course (status ENDED,
     * seats ended); the next committee of the same name, if created, takes over
     * its Secretary, open files and pending requests. Returns how many ended.
     */
    int endExpiredPeriods(java.time.LocalDate today);

    List<Membership> active(UUID committeeId);

    CompositionRules.Result composition(UUID committeeId);

    /** Composition after removing some seats and appointing others. */
    CompositionRules.Result simulate(UUID committeeId, Set<UUID> outgoing, List<Appointment> appointments);

    Map<String, Object> appoint(UUID committeeId, Appointment a);

    /** Appoints several people at once, sharing one term start; all or none. */
    Map<String, Object> appointMany(UUID committeeId, AppointMany req);

    Map<String, Object> changeRole(UUID committeeId, UUID membershipId, ChangeRole req);

    Membership end(UUID committeeId, UUID membershipId, String reason);

    /**
     * Replace one or all members. Replacement requires sound, recorded
     * reasons; replacing ALL members opens a new period of the committee.
     */
    Map<String, Object> replace(UUID committeeId, Replacement req);

    List<MembershipReplacement> replacements(UUID committeeId);

    List<Map<String, Object>> members(UUID committeeId);

    List<Map<String, Object>> candidates(UUID committeeId);
}
