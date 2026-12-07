package rw.gov.ptc.committee.dto;

import java.time.LocalDate;
import java.util.UUID;

/** A seat always ends with the committee period it starts in; no end date is given. */
public record Appointment(UUID userId, String role, LocalDate termStart,
                          String appointmentRef, UUID renewMembershipId) {
}
