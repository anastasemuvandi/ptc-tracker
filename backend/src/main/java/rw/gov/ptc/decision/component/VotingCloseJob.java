package rw.gov.ptc.decision.component;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.quartz.QuartzJobBean;
import rw.gov.ptc.decision.service.DecisionService;
import rw.gov.ptc.tenancy.TenantContext;

import java.time.Instant;
import java.util.UUID;

/** Quartz entry point: votes whose period has ended are closed and counted. */
@DisallowConcurrentExecution
public class VotingCloseJob extends QuartzJobBean {

    private static final Logger log = LoggerFactory.getLogger(VotingCloseJob.class);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DecisionService decisions;

    @Override
    protected void executeInternal(JobExecutionContext context) {
        Instant now = Instant.now();
        for (UUID institution : jdbc.queryForList("SELECT * FROM app_active_institution_ids()", UUID.class)) {
            try {
                TenantContext.runAs(new TenantContext.Scope(institution, null, false), () -> decisions.closeDue(now));
            } catch (RuntimeException e) {
                log.error("Closing due votes failed for institution {}", institution, e);
            }
        }
    }
}
