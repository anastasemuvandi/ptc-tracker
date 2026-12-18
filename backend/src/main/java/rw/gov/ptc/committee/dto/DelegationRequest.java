package rw.gov.ptc.committee.dto;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The Chairperson hands officer work to {@code delegateUserId} (Vice-Chairperson or Secretary) for these days;
 * without {@code endsOn}, until the Chairperson takes it back.
 */
public record DelegationRequest(UUID delegateUserId, LocalDate startsOn, LocalDate endsOn, String reason) {
}
