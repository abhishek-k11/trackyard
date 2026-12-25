-- Tells the API when jobs change, so open dashboards update at once instead of
-- asking again and again. PostgreSQL delivers it when the transaction commits
-- and merges repeats within one transaction.
CREATE FUNCTION announce_job_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_notify('jobs_changed', '');
    RETURN NULL;
END $$;

CREATE TRIGGER jobs_added AFTER INSERT ON jobs
    FOR EACH ROW EXECUTE FUNCTION announce_job_change();

-- Heartbeats don't change the status, so they stay silent.
CREATE TRIGGER jobs_status_changed AFTER UPDATE OF status ON jobs
    FOR EACH ROW WHEN (OLD.status IS DISTINCT FROM NEW.status)
    EXECUTE FUNCTION announce_job_change();
