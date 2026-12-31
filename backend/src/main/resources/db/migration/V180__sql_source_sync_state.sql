-- HEL-2279: a SQL source in `incremental` mode reads only rows beyond a cursor column and keeps them in the store of V170/V172.
--
-- Additive only, constant defaults (no table rewrite), no data DML, no new table: RLS, grants and the deletion of
-- `source_row_state` hold for the new columns.
--
-- `cursor_class` and `cursor_value` are the last value read, as canonical text; `cursor_rows` of the newest stored rows have it and
-- `cursor_digest` is the hash over the rows read at it. `sync_version` goes up with every write and clearing, so a sync writes only
-- what it read against. `last_synced_at` set means the source has synced.
--
-- Rollback: drop the columns; sources then read their whole query again.

ALTER TABLE source_row_state
  ADD COLUMN cursor_class      text,
  ADD COLUMN cursor_value      text,
  ADD COLUMN cursor_rows       int NOT NULL DEFAULT 0,
  ADD COLUMN cursor_digest     bytea,
  ADD COLUMN sync_version      bigint NOT NULL DEFAULT 0,
  ADD COLUMN last_synced_at    timestamptz,
  ADD COLUMN more_rows_waiting boolean NOT NULL DEFAULT false,
  ADD COLUMN older_rows_unread boolean NOT NULL DEFAULT false;
