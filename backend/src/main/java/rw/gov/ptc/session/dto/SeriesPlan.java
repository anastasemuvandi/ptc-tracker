package rw.gov.ptc.session.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** The sessions a series would create, and the chosen dates skipped because they are not working days. */
public record SeriesPlan(List<Instant> sessions, List<LocalDate> skipped) {
}
