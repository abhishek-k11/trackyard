package dev.trackyard.account;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param signup whether new people can make a team. Invites always work.
 * @param demo   whether visitors can try the app without an account
 */
@ConfigurationProperties("trackyard.accounts")
public record AccountProperties(@DefaultValue("true") boolean signup, @DefaultValue("false") boolean demo) {
}
