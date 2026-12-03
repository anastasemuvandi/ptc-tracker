package rw.gov.ptc.institution.dto;

import java.time.LocalDate;

/** A requester's access: category, and the period from {@code accessFrom} to {@code accessUntil} (short term only). */
public record RequesterAccess(String category, LocalDate accessFrom, LocalDate accessUntil) {
}
