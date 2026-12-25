package dev.trackyard.account;

import java.util.UUID;

/**
 * Who is making the request. Every query uses {@code teamId} from here, never
 * from the request itself, so nobody can ask for another team's data.
 *
 * @param userId the person, or null when an API key is used
 * @param demo   whether this is a visitor of the online demo
 */
public record Caller(UUID teamId, UUID userId, boolean owner, boolean demo) {
}
