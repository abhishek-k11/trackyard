package dev.trackyard.alert;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param slackAddress how Slack addresses start. Others are refused, so nobody can make a worker call another server */
@ConfigurationProperties("trackyard.alerts")
public record AlertProperties(@DefaultValue("https://hooks.slack.com/") String slackAddress) {
}
