package dev.trackyard.job;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Counts what a team's jobs did lately, for the overview. */
@Repository
public class ActivityRepository {

    /** @param start when this part of the period begins */
    public record Bar(Instant start, int completed, int failed) {
    }

    /** @param typicalMillis half of the jobs were faster than this, or null if there were none */
    public record Activity(List<Bar> bars, int completed, int failed, Long typicalMillis) {
    }

    private final JdbcTemplate jdbc;

    public ActivityRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The last {@code count} parts of {@code size} each, up to now. Quiet parts are included as zeros. */
    public Activity latest(UUID teamId, Duration size, int count) {
        long seconds = size.toSeconds();
        // Parts start at whole minutes or hours, so the bars don't shift with every look
        long last = jdbc.queryForObject("SELECT floor(extract(epoch FROM now()) / ?)::bigint * ?", Long.class,
                seconds, seconds);
        long first = last - (count - 1) * seconds;
        Map<Long, Bar> found = new HashMap<>();
        jdbc.query("""
                SELECT floor(extract(epoch FROM finished_at) / ?)::bigint * ? AS start,
                       count(*) FILTER (WHERE status = 'COMPLETED') AS completed,
                       count(*) FILTER (WHERE status = 'DEAD') AS failed
                FROM jobs
                WHERE team_id = ? AND status IN ('COMPLETED', 'DEAD') AND finished_at >= to_timestamp(?)
                GROUP BY 1
                """, (rs, row) -> found.put(rs.getLong("start"), new Bar(Instant.ofEpochSecond(rs.getLong("start")),
                rs.getInt("completed"), rs.getInt("failed"))), seconds, seconds, teamId, first);
        List<Bar> bars = new ArrayList<>();
        for (long start = first; start <= last; start += seconds) {
            bars.add(found.getOrDefault(start, new Bar(Instant.ofEpochSecond(start), 0, 0)));
        }
        Double typical = jdbc.queryForObject("""
                SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM finished_at - started_at)) * 1000
                FROM jobs
                WHERE team_id = ? AND status = 'COMPLETED' AND finished_at >= to_timestamp(?)
                """, Double.class, teamId, first);
        return new Activity(bars, bars.stream().mapToInt(Bar::completed).sum(),
                bars.stream().mapToInt(Bar::failed).sum(), typical == null ? null : Math.round(typical));
    }
}
