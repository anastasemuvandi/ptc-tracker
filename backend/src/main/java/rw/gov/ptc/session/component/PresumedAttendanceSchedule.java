package rw.gov.ptc.session.component;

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

/** Every minute: planned sessions whose start has come are opened, members presumed present. */
@Configuration
@ConditionalOnProperty(name = {"ptc.reminders.enabled", "ptc.presumed-attendance.enabled"}, havingValue = "true", matchIfMissing = true)
public class PresumedAttendanceSchedule {

    @Bean
    public JobDetail presumedAttendanceJobDetail() {
        return JobBuilder.newJob(PresumedAttendanceJob.class).withIdentity("presumed-attendance").storeDurably().build();
    }

    @Bean
    public Trigger presumedAttendanceTrigger(JobDetail presumedAttendanceJobDetail,
                                             @Value("${ptc.presumed-attendance.cron:0 * * * * ?}") String cron) {
        return TriggerBuilder.newTrigger().forJob(presumedAttendanceJobDetail).withIdentity("presumed-attendance-trigger")
                .withSchedule(CronScheduleBuilder.cronSchedule(cron).inTimeZone(TimeZone.getTimeZone("Africa/Kigali")))
                .build();
    }
}
