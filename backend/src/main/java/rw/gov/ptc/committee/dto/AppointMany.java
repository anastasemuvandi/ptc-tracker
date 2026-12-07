package rw.gov.ptc.committee.dto;

import java.time.LocalDate;
import java.util.List;

/** Several people appointed at once: one common term start, a role and a reference for each. */
public record AppointMany(LocalDate termStart, List<Appointment> appointments) {
}
