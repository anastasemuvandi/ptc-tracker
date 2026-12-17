package rw.gov.ptc.committee.component;

import org.quartz.CronScheduleBuilder;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.TimeZone;

/** Shortly after midnight (Africa/Kigali): a period ends at the close of its last day. */
@Configuration
@ConditionalOnProperty(name = "ptc.reminders.enabled", havingValue = "true", matchIfMissing = true)
public class CommitteePeriodSchedule {

    @Bean
    public JobDetail committeePeriodJobDetail() {
        return JobBuilder.newJob(CommitteePeriodJob.class).withIdentity("committee-periods").storeDurably().build();
    }

    @Bean
    public Trigger committeePeriodTrigger(JobDetail committeePeriodJobDetail,
                                          @Value("${ptc.committee-periods.cron:0 2 0 * * ?}") String cron) {
        return TriggerBuilder.newTrigger().forJob(committeePeriodJobDetail).withIdentity("committee-periods-trigger")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron).inTimeZone(TimeZone.getTimeZone("Africa/Kigali")))
                .build();
    }
}
