package dev.trackyard.job;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Saves what jobs write to their log.
 *
 * <p>A handler never waits for the database here. Lines are collected and saved
 * by one thread, a few times a second. That keeps chatty jobs fast, and an
 * interrupted handler can't break a database connection. If a worker crashes,
 * its last lines can get lost.
 */
@Component
public class JobLogs implements AutoCloseable {

    /** {@code attempt} starts at 1 again when a dead job is retried by hand. */
    public record Line(long id, int attempt, Instant at, String text) {
    }

    private record NewLine(Job job, long nanos, String text) {
    }

    private static final Logger log = LoggerFactory.getLogger(JobLogs.class);
    private static final int MAX_LINES = 500;
    private static final int MAX_LENGTH = 2000;
    private static final int MAX_SHOWN = 1000;
    private static final int PAUSE_MILLIS = 200;

    private final JdbcTemplate jdbc;
    private final JobNews news;
    private List<NewLine> waiting = new ArrayList<>();
    private boolean closed;
    private Thread writer;

    public JobLogs(JdbcTemplate jdbc, JobNews news) {
        this.jdbc = jdbc;
        this.news = news;
    }

    /** The log for one attempt. After 500 lines it stops, so a loop can't fill the database. */
    public JobLog open(Job job) {
        AtomicInteger lines = new AtomicInteger();
        return text -> {
            int count = lines.incrementAndGet();
            if (count <= MAX_LINES) {
                write(job, text);
            } else if (count == MAX_LINES + 1) {
                write(job, "The log is full. Later lines are left out.");
            }
        };
    }

    public synchronized void write(Job job, String text) {
        // PostgreSQL text can't hold a zero character
        String clean = String.valueOf(text).replace("\0", "").strip();
        String line = clean.length() <= MAX_LENGTH ? clean : clean.substring(0, MAX_LENGTH) + "…";
        waiting.add(new NewLine(job, System.nanoTime(), line));
        if (writer == null) {
            writer = Thread.ofPlatform().daemon().name("job-logs").start(this::saveAll);
        }
        notifyAll();
    }

    /** The newest lines of a job, oldest first. */
    public List<Line> list(UUID teamId, UUID jobId) {
        return jdbc.query("""
                SELECT * FROM (
                    SELECT l.* FROM job_logs l JOIN jobs j ON j.id = l.job_id
                    WHERE l.job_id = ? AND j.team_id = ?
                    ORDER BY l.id DESC LIMIT ?) newest
                ORDER BY id
                """, (rs, row) -> new Line(rs.getLong("id"), rs.getInt("attempt"),
                        rs.getTimestamp("at").toInstant(), rs.getString("line")), jobId, teamId, MAX_SHOWN);
    }

    private void saveAll() {
        try {
            while (true) {
                List<NewLine> lines;
                synchronized (this) {
                    while (waiting.isEmpty() && !closed) {
                        wait();
                    }
                    if (waiting.isEmpty()) {
                        return;
                    }
                    lines = waiting;
                    waiting = new ArrayList<>();
                }
                save(lines);
                Thread.sleep(PAUSE_MILLIS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void save(List<NewLine> lines) {
        try {
            long now = System.nanoTime();
            // The time comes from the database clock, like all others. A job can be deleted while it runs
            jdbc.batchUpdate("""
                    INSERT INTO job_logs (job_id, attempt, at, line)
                    SELECT id, ?, clock_timestamp() - ? * interval '1 millisecond', ? FROM jobs WHERE id = ?
                    """, lines, 100, (statement, line) -> {
                        statement.setInt(1, line.job().attempts());
                        statement.setLong(2, (now - line.nanos()) / 1_000_000);
                        statement.setString(3, line.text());
                        statement.setObject(4, line.job().id());
                    });
        } catch (RuntimeException e) {
            log.warn("Could not save {} lines of job logs: {}", lines.size(), e.getMessage());
        }
        lines.stream().map(line -> line.job().teamId()).distinct().forEach(news::changed);
    }

    /** Saves what is left before the program stops. */
    @Override
    public void close() {
        Thread last;
        synchronized (this) {
            closed = true;
            notifyAll();
            last = writer;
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
