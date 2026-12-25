-- Links for people who forgot their password. Only the hash is stored, as with sessions.
CREATE TABLE password_resets (
    token_hash text        PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users ON DELETE CASCADE,
    expires_at timestamptz NOT NULL
);

CREATE INDEX password_resets_user_idx ON password_resets (user_id);
