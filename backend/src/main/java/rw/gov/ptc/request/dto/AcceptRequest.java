package rw.gov.ptc.request.dto;

import java.time.LocalDate;
import java.util.UUID;

/**
 * What the officer adds when registering the request as a file. The contract is
 * not chosen here: it is the one the requester referred to, if any.
 */
public record AcceptRequest(UUID committeeId, UUID procurementOfficerId, LocalDate targetDate, String title) {
}
