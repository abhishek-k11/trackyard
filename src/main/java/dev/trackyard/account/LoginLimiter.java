package dev.trackyard.account;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Component;

/** Slows down password guessing: after 10 wrong tries, wait 15 minutes. */
@Component
public class LoginLimiter {

    private static final int MAX_FAILURES = 10;
    private static final long WINDOW_NANOS = Duration.ofMinutes(15).toNanos();
    private static final int CLEAN_UP_SIZE = 10_000;

    private record Failures(int count, long since) {

        boolean expired() {
            return System.nanoTime() - since > WINDOW_NANOS;
        }
    }

    private final ConcurrentMap<String, Failures> failures = new ConcurrentHashMap<>();

    /** @param who the email together with the network address, so nobody can lock out someone else */
    public boolean isBlocked(String who) {
        Failures found = failures.get(who);
        return found != null && !found.expired() && found.count() >= MAX_FAILURES;
    }

    public void failed(String who) {
        if (failures.size() > CLEAN_UP_SIZE) {
            failures.values().removeIf(Failures::expired);
        }
        failures.merge(who, new Failures(1, System.nanoTime()), (old, first) ->
                old.expired() ? first : new Failures(old.count() + 1, old.since()));
    }

    public void succeeded(String who) {
        failures.remove(who);
    }
}
