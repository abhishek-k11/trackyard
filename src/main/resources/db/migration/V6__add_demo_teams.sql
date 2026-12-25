-- Visitors of the online demo get a team of their own, which is deleted after a day.
ALTER TABLE teams ADD COLUMN is_demo boolean NOT NULL DEFAULT false;
CREATE INDEX teams_demo_idx ON teams (created_at) WHERE is_demo;
