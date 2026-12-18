package rw.gov.ptc.file.dto;

import java.time.LocalDate;

/** A new target date for a file, with the reason for the change. */
public record TargetRequest(LocalDate targetDate, String reason, Long version) {
}
