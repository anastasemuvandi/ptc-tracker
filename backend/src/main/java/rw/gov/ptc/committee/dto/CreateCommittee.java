package rw.gov.ptc.committee.dto;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The CBM picks one of the institution's committee names and the start of the
 * committee's period; the end follows from the period length.
 */
public record CreateCommittee(UUID nameId, LocalDate periodStart) {
}
