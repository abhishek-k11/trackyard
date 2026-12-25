CREATE TABLE jobs (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    -- Every job belongs to a team. Teams arrive in a later step, so for now all
    -- jobs use this default one. Adding the column later would be much harder.
    team_id         uuid        NOT NULL DEFAULT '00000000-0000-0000-0000-000000000001',
    type            text        NOT NULL,
    payload         jsonb       NOT NULL DEFAULT '{}',
    status          text        NOT NULL DEFAULT 'PENDING'
                    CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'DEAD')),
    priority        int         NOT NULL DEFAULT 0,
    attempts        int         NOT NULL DEFAULT 0,
    max_attempts    int         NOT NULL DEFAULT 4 CHECK (max_attempts > 0),
    run_at          timestamptz NOT NULL DEFAULT now(),
    idempotency_key text,
    locked_by       text,
    heartbeat_at    timestamptz,
    last_error      text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    started_at      timestamptz,
    finished_at     timestamptz,
    UNIQUE (team_id, idempotency_key)
);

-- Finds the next job to run. It only covers waiting jobs, so it stays small
-- even with millions of finished ones.
CREATE INDEX jobs_waiting_idx ON jobs (priority DESC, run_at) WHERE status = 'PENDING';

-- Finds running jobs whose worker has gone quiet.
CREATE INDEX jobs_running_idx ON jobs (heartbeat_at) WHERE status = 'RUNNING';

-- Lists the newest jobs.
CREATE INDEX jobs_created_idx ON jobs (created_at DESC);
