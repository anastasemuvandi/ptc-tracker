package rw.gov.ptc.decision.component;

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

/** Every 15 seconds: votes whose period has ended are closed. */
@Configuration
@ConditionalOnProperty(name = {"ptc.reminders.enabled", "ptc.voting-close.enabled"}, havingValue = "true", matchIfMissing = true)
public class VotingCloseSchedule {

    @Bean
    public JobDetail votingCloseJobDetail() {
        return JobBuilder.newJob(VotingCloseJob.class).withIdentity("voting-close").storeDurably().build();
    }

    @Bean
    public Trigger votingCloseTrigger(JobDetail votingCloseJobDetail,
                                      @Value("${ptc.voting-close.cron:0/15 * * * * ?}") String cron) {
        return TriggerBuilder.newTrigger().forJob(votingCloseJobDetail).withIdentity("voting-close-trigger")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron).inTimeZone(TimeZone.getTimeZone("Africa/Kigali")))
                .build();
    }
}
