package dev.trackyard.handlers;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param allowPrivate whether http.request jobs may reach addresses inside your own network */
@ConfigurationProperties("trackyard.http")
public record HttpProperties(@DefaultValue("false") boolean allowPrivate) {
}
