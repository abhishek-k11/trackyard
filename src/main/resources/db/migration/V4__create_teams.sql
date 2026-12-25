CREATE TABLE teams (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    name       text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- Everything made before accounts existed belongs to this team. The first
-- person to sign up takes it over (see Accounts.signUp).
INSERT INTO teams (id, name) VALUES ('00000000-0000-0000-0000-000000000001', 'First team');

CREATE TABLE users (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    team_id       uuid        NOT NULL REFERENCES teams,
    email         text        NOT NULL UNIQUE CHECK (email = lower(email)),
    password_hash text        NOT NULL,
    -- Owners manage members, invites and API keys
    is_owner      boolean     NOT NULL,
    created_at    timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX users_team_idx ON users (team_id);

-- Sessions, API keys and invites are stored only as hashes. Someone who reads
-- the database can't use them.
CREATE TABLE sessions (
    token_hash text        PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users ON DELETE CASCADE,
    expires_at timestamptz NOT NULL
);

CREATE INDEX sessions_user_idx ON sessions (user_id);

CREATE TABLE api_keys (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    team_id      uuid        NOT NULL REFERENCES teams,
    name         text        NOT NULL,
    key_hash     text        NOT NULL UNIQUE,
    -- The first characters, so people can tell their keys apart
    hint         text        NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    last_used_at timestamptz
);

CREATE INDEX api_keys_team_idx ON api_keys (team_id);

CREATE TABLE invites (
    token_hash text        PRIMARY KEY,
    team_id    uuid        NOT NULL REFERENCES teams,
    expires_at timestamptz NOT NULL
);

-- Without a default, code that forgets the team fails instead of mixing teams up.
ALTER TABLE jobs ALTER COLUMN team_id DROP DEFAULT, ADD FOREIGN KEY (team_id) REFERENCES teams;
ALTER TABLE workflows ALTER COLUMN team_id DROP DEFAULT, ADD FOREIGN KEY (team_id) REFERENCES teams;

DROP INDEX jobs_created_idx;
CREATE INDEX jobs_team_created_idx ON jobs (team_id, created_at DESC);
CREATE INDEX jobs_team_status_idx ON jobs (team_id, status);

-- Says which team's jobs changed, so other teams' dashboards stay quiet.
CREATE OR REPLACE FUNCTION announce_job_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_notify('jobs_changed', NEW.team_id::text);
    RETURN NULL;
END $$;
