-- The trigger sent NOTIFY from every transaction that changed a job. PostgreSQL
-- lets such transactions commit only one at a time, so under load all workers
-- waited for each other and adding workers made nothing faster. JobNews now
-- sends the same news in small groups, outside those transactions.
DROP TRIGGER jobs_added ON jobs;
DROP TRIGGER jobs_status_changed ON jobs;
DROP FUNCTION announce_job_change();
