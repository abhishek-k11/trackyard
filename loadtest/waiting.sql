-- How long jobs waited before they started, in milliseconds: median | 95% | 99% | longest
-- The first 10 seconds are skipped, while everything warms up.
SELECT round(percentile_disc(0.50) WITHIN GROUP (ORDER BY ms)),
       round(percentile_disc(0.95) WITHIN GROUP (ORDER BY ms)),
       round(percentile_disc(0.99) WITHIN GROUP (ORDER BY ms)),
       round(max(ms))
FROM (
    SELECT extract(epoch FROM started_at - created_at) * 1000 AS ms
    FROM jobs
    WHERE created_at > (SELECT min(created_at) + interval '10 seconds' FROM jobs)
) waits;
