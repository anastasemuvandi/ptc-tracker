package rw.gov.ptc.session.dto;

import java.time.Instant;

/** A member's own check-in; capture time and base version order offline writes like {@link Mark}. */
public record CheckIn(Instant clientRecordedAt, Long baseVersion) {
}
