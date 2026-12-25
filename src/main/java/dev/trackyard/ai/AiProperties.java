package dev.trackyard.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param key   an Anthropic API key. Without one, everything else works and only the AI help is off
 * @param model which Claude model answers
 * @param url   where the API is
 */
@ConfigurationProperties("trackyard.ai")
public record AiProperties(
        @DefaultValue("") String key,
        @DefaultValue("claude-haiku-5-5") String model,
        @DefaultValue("https://api.anthropic.com") String url) {

    boolean hasKey() {
        return !key.isBlank();
    }

    /** Leaves the key out, so it can't end up in a log. */
    @Override
    public String toString() {
        return "AiProperties[key=" + (hasKey() ? "(hidden)" : "none") + ", model=" + model + ", url=" + url + "]";
    }
}
