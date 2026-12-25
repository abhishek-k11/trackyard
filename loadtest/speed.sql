-- completed | ran exactly once | added per second | finished per second
-- The finishing speed skips the first quarter, while the workers warm up, and
-- the last few jobs, when some slots are already empty.
SELECT count(*) FILTER (WHERE status = 'COMPLETED'),
       count(*) FILTER (WHERE attempts = 1),
       round(count(*) / extract(epoch FROM max(created_at) - min(created_at))),
       round(0.7 * count(*) / extract(epoch FROM
           percentile_disc(0.95) WITHIN GROUP (ORDER BY finished_at)
         - percentile_disc(0.25) WITHIN GROUP (ORDER BY finished_at)))
FROM jobs;
