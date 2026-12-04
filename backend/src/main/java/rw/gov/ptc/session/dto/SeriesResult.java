package rw.gov.ptc.session.dto;

import rw.gov.ptc.session.entity.CommitteeSession;

import java.time.LocalDate;
import java.util.List;

public record SeriesResult(List<CommitteeSession> sessions, List<LocalDate> skipped, List<LocalDate> taken) {
}
