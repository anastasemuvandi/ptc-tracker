package rw.gov.ptc.institution.dto;

import java.time.LocalDate;

/**
 * A consultant's (requester's) access: category, the period from {@code accessFrom} to
 * {@code accessUntil} (short term only), their position and financing agency (each kept when not given).
 */
public record RequesterAccess(String category, LocalDate accessFrom, LocalDate accessUntil, String position, String financingAgency) {
}
