package rw.gov.ptc.session.component;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.quartz.QuartzJobBean;
import rw.gov.ptc.session.service.AttendanceService;
import rw.gov.ptc.tenancy.TenantContext;

import java.time.Instant;
import java.util.UUID;

/**
 * Quartz entry point: once a planned session's scheduled start has come, every
 * member without a mark is presumed present, even before an officer opens it.
 */
@DisallowConcurrentExecution
public class PresumedAttendanceJob extends QuartzJobBean {

    private static final Logger log = LoggerFactory.getLogger(PresumedAttendanceJob.class);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AttendanceService attendance;

    @Override
    protected void executeInternal(JobExecutionContext context) {
        Instant now = Instant.now();
        for (UUID institution : jdbc.queryForList("SELECT * FROM app_active_institution_ids()", UUID.class)) {
            try {
                TenantContext.runAs(new TenantContext.Scope(institution, null, false), () -> attendance.presumeAtScheduledStart(now));
            } catch (RuntimeException e) {
                log.error("Presuming attendance failed for institution {}", institution, e);
            }
        }
    }
}
