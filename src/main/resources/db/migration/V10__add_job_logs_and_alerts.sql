-- What jobs say while they work. Deleted together with the job.
CREATE TABLE job_logs (
    id      bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    job_id  uuid        NOT NULL REFERENCES jobs ON DELETE CASCADE,
    attempt int         NOT NULL,
    at      timestamptz NOT NULL,
    line    text        NOT NULL
);

CREATE INDEX job_logs_job_idx ON job_logs (job_id, id);

-- Who hears about failed workflows. Null means nobody.
ALTER TABLE teams
    ADD COLUMN alert_emails text,
    -- Anyone who has this address can post to the channel, so the API never shows it
    ADD COLUMN alert_slack_url text;
