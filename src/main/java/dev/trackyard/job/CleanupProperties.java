package dev.trackyard.job;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param keepFinished how long finished jobs and runs are kept */
@ConfigurationProperties("trackyard.cleanup")
public record CleanupProperties(@DefaultValue("30d") Duration keepFinished) {
}
