package dev.trackyard.workflow;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.springframework.scheduling.support.CronExpression;

/**
 * When a workflow starts by itself.
 *
 * @param cron the usual five fields: minute, hour, day of month, month, day of week
 * @param zone the time zone the hours are in, such as "Asia/Kolkata"
 */
public record Schedule(String cron, String zone) {

    /** @throws IllegalArgumentException with a message for the user if something is wrong */
    public static void check(Schedule schedule) {
        String cron = schedule.cron();
        if (cron == null || cron.length() > 100 || cron.strip().split("\\s+").length != 5) {
            throw new IllegalArgumentException(
                    "A schedule needs five parts: minute, hour, day of month, month and day of week."
                            + " Example: 0 9 * * 1-5 is every weekday at 9:00");
        }
        try {
            ZoneId.of(schedule.zone() == null ? "" : schedule.zone());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("Unknown time zone '" + schedule.zone() + "'. Example: Asia/Kolkata");
        }
        try {
            if (schedule.nextAfter(Instant.now()) != null) {
                return;
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("'" + cron + "' isn't a valid schedule");
        }
        throw new IllegalArgumentException("'" + cron + "' never happens");
    }

    /** Null if there is no next time. */
    Instant nextAfter(Instant time) {
        // Spring's version of cron starts with an extra field for seconds
        ZonedDateTime next = CronExpression.parse("0 " + cron.strip()).next(time.atZone(ZoneId.of(zone)));
        return next == null ? null : next.toInstant();
    }
}
