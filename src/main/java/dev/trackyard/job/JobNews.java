package dev.trackyard.job;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Tells other processes that jobs changed, using PostgreSQL's NOTIFY.
 *
 * <p>Transactions that send NOTIFY can only commit one at a time, across the
 * whole database. So jobs must not send it from their own transactions. This
 * collects the news and sends it separately: at once when things are quiet, and
 * at most 20 times a second when they aren't.
 *
 * <p>News can get lost if a process crashes. Nothing depends on it: workers
 * also look for jobs on their own, and dashboards catch up with the next change.
 */
@Component
public class JobNews implements AutoCloseable {

    /** Something changed. The message is the team's id. */
    public static final String CHANGED = "jobs_changed";
    /** A job may be ready to run. */
    public static final String READY = "jobs_ready";

    private static final Logger log = LoggerFactory.getLogger(JobNews.class);
    private static final int PAUSE_MILLIS = 50;
    private static final int PAUSE_AFTER_ERROR_MILLIS = 1000;

    private final JdbcTemplate jdbc;
    private final Set<UUID> changedTeams = new HashSet<>();
    private boolean jobReady;
    private boolean closed;
    private Thread sender;

    public JobNews(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Call this after the change is committed, or listeners would look too early. */
    public synchronized void changed(UUID teamId) {
        changedTeams.add(teamId);
        if (sender == null) {
            sender = Thread.ofPlatform().daemon().name("job-news").start(this::sendAll);
        }
        notifyAll();
    }

    /** Like {@link #changed}, and also wakes up workers that have nothing to do. */
    public synchronized void ready(UUID teamId) {
        jobReady = true;
        changed(teamId);
    }

    private void sendAll() {
        try {
            while (true) {
                Set<UUID> teams;
                boolean ready;
                synchronized (this) {
                    while (changedTeams.isEmpty() && !closed) {
                        wait();
                    }
                    if (changedTeams.isEmpty()) {
                        return;
                    }
                    teams = Set.copyOf(changedTeams);
                    ready = jobReady;
                    changedTeams.clear();
                    jobReady = false;
                }
                Thread.sleep(send(teams, ready) ? PAUSE_MILLIS : PAUSE_AFTER_ERROR_MILLIS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean send(Set<UUID> teams, boolean ready) {
        try {
            if (ready) {
                jdbc.query("SELECT pg_notify(?, '')", (rs, row) -> null, READY);
            }
            jdbc.query("SELECT pg_notify(?, team) FROM unnest(string_to_array(?, ',')) team", (rs, row) -> null,
                    CHANGED, teams.stream().map(UUID::toString).collect(Collectors.joining(",")));
            return true;
        } catch (RuntimeException e) {
            log.warn("Could not announce changed jobs: {}", e.getMessage());
            return false;
        }
    }

    /** Sends what is left before the program stops. */
    @Override
    public void close() {
        Thread last;
        synchronized (this) {
            closed = true;
            notifyAll();
            last = sender;
        }
        if (last != null) {
            try {
                last.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
