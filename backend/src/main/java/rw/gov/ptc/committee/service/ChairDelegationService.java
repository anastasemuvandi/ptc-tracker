package rw.gov.ptc.committee.service;

import rw.gov.ptc.committee.dto.DelegationRequest;
import rw.gov.ptc.committee.entity.ChairDelegation;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The Chairperson's officer work, handed for a period to the Vice-Chairperson or the Secretary. */
public interface ChairDelegationService {

    /** Delegations of the committee, current and upcoming first, with the delegate's name. */
    List<Map<String, Object>> list(UUID committeeId);

    ChairDelegation grant(UUID committeeId, DelegationRequest req);

    ChairDelegation revoke(UUID committeeId, UUID delegationId);

    /** What the signed-in user may do as an officer today, per committee where they hold an officer seat. */
    List<Map<String, Object>> myRights();
}
