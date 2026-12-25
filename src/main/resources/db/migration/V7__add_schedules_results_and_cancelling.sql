-- What a job returned. Later steps of a workflow can use it.
ALTER TABLE jobs ADD COLUMN result jsonb;

-- When a workflow starts by itself, if it does.
ALTER TABLE workflows
    ADD COLUMN schedule_cron text,
    ADD COLUMN schedule_zone text,
    ADD COLUMN next_run_at timestamptz;

CREATE INDEX workflows_due_idx ON workflows (next_run_at) WHERE next_run_at IS NOT NULL;

ALTER TABLE workflow_runs
    ADD COLUMN scheduled boolean NOT NULL DEFAULT false,
    DROP CONSTRAINT workflow_runs_status_check,
    ADD CONSTRAINT workflow_runs_status_check
        CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED'));
