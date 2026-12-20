-- Slice 3: what the outreach agent needs to place the call, taken from the winning record.
-- Served in response bodies only; never in URLs or logs.
ALTER TABLE golden_members ADD COLUMN display_name       TEXT;
ALTER TABLE golden_members ADD COLUMN phone              TEXT;
ALTER TABLE golden_members ADD COLUMN preferred_language TEXT;

-- Which GoldenRecordBuilder version wrote the row. Rows written by an older builder are
-- rebuilt from source records at startup, so a builder change never leaves stale rows.
-- Existing rows predate this column: they get 1 and are rebuilt.
ALTER TABLE golden_members ADD COLUMN builder_version INT NOT NULL DEFAULT 1;
CREATE INDEX golden_members_builder_version_idx ON golden_members (builder_version);
