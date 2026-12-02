package rw.gov.ptc.session.dto;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/** A series of ordinary sessions: each chosen weekday (MONDAY…SUNDAY) from {@code from} to {@code to}, at {@code time} Kigali time. */
public record SeriesRequest(UUID committeeId, List<String> weekdays, LocalDate from, LocalDate to, LocalTime time,
                            String location, String shortNoticeReason) {
}
