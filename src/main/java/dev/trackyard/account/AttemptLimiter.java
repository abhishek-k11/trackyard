package dev.trackyard.account;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Blocks someone who does something too often. It counts in memory, so a restart starts over. */
public class AttemptLimiter {

    private static final int CLEAN_UP_SIZE = 10_000;

    private record Attempts(int count, long since) {
    }

    private final int max;
    private final long windowNanos;
    private final ConcurrentMap<String, Attempts> attempts = new ConcurrentHashMap<>();

    /** Allows {@code max} attempts, counted from the first one until {@code window} has passed. */
    public AttemptLimiter(int max, Duration window) {
        this.max = max;
        this.windowNanos = window.toNanos();
    }

    public boolean isBlocked(String who) {
        Attempts found = attempts.get(who);
        return found != null && !expired(found) && found.count() >= max;
    }

    public void count(String who) {
        if (attempts.size() > CLEAN_UP_SIZE) {
            attempts.values().removeIf(this::expired);
        }
        attempts.merge(who, new Attempts(1, System.nanoTime()), (old, first) ->
                expired(old) ? first : new Attempts(old.count() + 1, old.since()));
    }

    public void reset(String who) {
        attempts.remove(who);
    }

    private boolean expired(Attempts found) {
        return System.nanoTime() - found.since() > windowNanos;
    }
}
