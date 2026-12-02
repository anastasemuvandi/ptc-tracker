package rw.gov.ptc.session.service;

import rw.gov.ptc.session.dto.SeriesPlan;
import rw.gov.ptc.session.dto.SeriesRequest;
import rw.gov.ptc.session.dto.SeriesResult;
import rw.gov.ptc.session.dto.SessionRequest;
import rw.gov.ptc.session.entity.CommitteeSession;

/**
 * Schedules a session together with its first agenda: normal activities
 * (files of the committee) and submitted requests, which are accepted as
 * files of the committee. All or nothing.
 */
public interface SchedulingService {

    CommitteeSession schedule(SessionRequest req);

    /** The ordinary sessions a series would create (Chairperson or Secretary); nothing is saved. */
    SeriesPlan previewSeries(SeriesRequest req);

    /** Creates every ordinary session of the series, without agenda. All or nothing. */
    SeriesResult scheduleSeries(SeriesRequest req);
}
