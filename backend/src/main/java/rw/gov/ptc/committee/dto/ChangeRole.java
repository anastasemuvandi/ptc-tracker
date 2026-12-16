package rw.gov.ptc.committee.dto;

/** A new role on the same seat: term and consecutive-term count are kept. */
public record ChangeRole(String role, String appointmentRef) {
}
