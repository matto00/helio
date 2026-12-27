-- HEL-606: webhook sources in `incremental` mode keep the rows of several deliveries. Additive only, no data DML.
--
-- `skipped_rows`: leading rows of a delivery already dropped by the cap (the text is not rewritten). `heap_bytes`: what a read of the delivery
-- claims from the rows pool; NULL for a delivery stored in `replace` mode, before this migration, or by an older instance.
--
-- `source_row_state` holds, per source, how nested paths are flattened (`shape`) and what has been dropped. A row exists while the source is
-- `incremental`, and after a switch back until the next delivery. It goes with its source. RLS as V170's tables; the engine read runs on the
-- privileged pool, so helio_privileged is granted explicitly.
--
-- Rollback: drop the table and both columns; sources in `incremental` mode then behave as `replace`.

ALTER TABLE webhook_payloads
  ADD COLUMN skipped_rows int NOT NULL DEFAULT 0,
  ADD COLUMN heap_bytes   bigint;

CREATE TABLE source_row_state (
  data_source_id  text        PRIMARY KEY REFERENCES data_sources(id) ON DELETE CASCADE,
  shape           jsonb       NOT NULL,
  dropped_rows    bigint      NOT NULL DEFAULT 0,
  last_dropped_at timestamptz
);

ALTER TABLE source_row_state ENABLE ROW LEVEL SECURITY;
ALTER TABLE source_row_state FORCE ROW LEVEL SECURITY;
CREATE POLICY source_row_state_owner ON source_row_state
  USING (EXISTS (SELECT 1 FROM data_sources ds WHERE ds.id = source_row_state.data_source_id
                 AND ds.owner_id = current_setting('app.current_user_id')::uuid))
  WITH CHECK (EXISTS (SELECT 1 FROM data_sources ds WHERE ds.id = source_row_state.data_source_id
                      AND ds.owner_id = current_setting('app.current_user_id')::uuid));

GRANT SELECT, INSERT, UPDATE, DELETE ON source_row_state TO helio_privileged;
