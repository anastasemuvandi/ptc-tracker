package rw.gov.ptc.session.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * The sessions a series would create, the chosen dates skipped because they are not
 * working days, and those skipped because the committee already has a session that day.
 */
public record SeriesPlan(List<Instant> sessions, List<LocalDate> skipped, List<LocalDate> taken) {
}
