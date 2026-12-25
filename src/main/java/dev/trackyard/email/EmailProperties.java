package dev.trackyard.email;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The email server (SMTP). Without one, everything else works, but no email can be sent.
 *
 * @param host   such as smtp.gmail.com
 * @param port   587 for most servers, or 465 for those that use TLS from the start
 * @param from   who emails come from. The user name if left out
 * @param appUrl where people open Trackyard, for links in emails
 */
@ConfigurationProperties("trackyard.email")
public record EmailProperties(
        @DefaultValue("") String host,
        @DefaultValue("587") int port,
        @DefaultValue("") String user,
        @DefaultValue("") String password,
        @DefaultValue("") String from,
        @DefaultValue("http://localhost:8080") String appUrl) {

    /** Leaves the password out, so it can't end up in a log. */
    @Override
    public String toString() {
        return "EmailProperties[host=" + host + ", port=" + port + ", user=" + user + ", from=" + from + "]";
    }
}
