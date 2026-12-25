-- A workflow is a saved recipe: a list of steps and which steps each one waits for.
CREATE TABLE workflows (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    team_id    uuid        NOT NULL DEFAULT '00000000-0000-0000-0000-000000000001',
    name       text        NOT NULL,
    steps      jsonb       NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (team_id, name)
);

-- One run of a workflow. Each of its steps is an ordinary row in the jobs table.
CREATE TABLE workflow_runs (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    workflow_id uuid        NOT NULL REFERENCES workflows,
    status      text        NOT NULL DEFAULT 'RUNNING'
                CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED')),
    created_at  timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz
);

CREATE INDEX workflow_runs_workflow_idx ON workflow_runs (workflow_id, created_at DESC);

ALTER TABLE jobs
    ADD COLUMN workflow_run_id uuid REFERENCES workflow_runs,
    ADD COLUMN step_name text,
    ADD UNIQUE (workflow_run_id, step_name),
    DROP CONSTRAINT jobs_status_check,
    ADD CONSTRAINT jobs_status_check
        CHECK (status IN ('BLOCKED', 'PENDING', 'RUNNING', 'COMPLETED', 'DEAD', 'CANCELLED'));

-- job_id may start only after depends_on has completed.
CREATE TABLE job_dependencies (
    job_id     uuid NOT NULL REFERENCES jobs ON DELETE CASCADE,
    depends_on uuid NOT NULL REFERENCES jobs ON DELETE CASCADE,
    PRIMARY KEY (job_id, depends_on)
);

CREATE INDEX job_dependencies_depends_on_idx ON job_dependencies (depends_on);
