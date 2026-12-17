package rw.gov.ptc.committee.dto;

import java.time.LocalDate;

/** Size and regulator authorisation; the name comes from the committee names in Settings. */
public record UpdateCommittee(Integer size, String regulatorAuthRef, LocalDate regulatorAuthDate, Long version) {
}
