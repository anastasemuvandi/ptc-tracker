package rw.gov.ptc.committee.component;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.quartz.QuartzJobBean;
import rw.gov.ptc.committee.service.CommitteeService;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.tenancy.TenantContext;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Quartz entry point: committees whose period has run its course end, and the next
 * committee of the same name takes over their Secretary, open files and requests.
 */
@DisallowConcurrentExecution
public class CommitteePeriodJob extends QuartzJobBean {

    private static final Logger log = LoggerFactory.getLogger(CommitteePeriodJob.class);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CommitteeService committees;

    @Override
    protected void executeInternal(JobExecutionContext context) {
        LocalDate today = Time.today();
        for (UUID institution : jdbc.queryForList("SELECT * FROM app_active_institution_ids()", UUID.class)) {
            try {
                TenantContext.runAs(new TenantContext.Scope(institution, null, false), () -> committees.endExpiredPeriods(today));
            } catch (RuntimeException e) {
                log.error("Ending committee periods failed for institution {}", institution, e);
            }
        }
    }
}
