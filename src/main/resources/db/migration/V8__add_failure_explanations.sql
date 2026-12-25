-- What the AI said about a failed job. Kept, so asking twice doesn't cost twice.
CREATE TABLE failure_explanations (
    job_id      uuid        PRIMARY KEY REFERENCES jobs ON DELETE CASCADE,
    -- The error it is about. After a new error, the old explanation no longer counts.
    error       text        NOT NULL,
    explanation jsonb       NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);
