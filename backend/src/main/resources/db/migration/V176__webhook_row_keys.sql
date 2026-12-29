-- HEL-609: an `incremental` source may recognise a repeated row by its key and a repeated delivery by the id its sender gives it.
--
-- Additive only, constant defaults (no table rewrite), no data DML.
--
-- `webhook_payloads.row_keys`: 16 bytes of hash per row of `rows`, NULL while the source has no key. The counters of
-- `source_row_state` are what was left out, replaced or could not be compared. `source_delivery_ids` holds the hashes of the newest
-- delivery ids of a source that skips repeats; it goes with its source. RLS as V170's tables; helio_privileged is granted explicitly.
--
-- Rollback: drop the table and the columns; sources then add every row.

ALTER TABLE webhook_payloads ADD COLUMN row_keys bytea;

ALTER TABLE source_row_state
  ADD COLUMN left_out_rows         bigint NOT NULL DEFAULT 0,
  ADD COLUMN replaced_rows         bigint NOT NULL DEFAULT 0,
  ADD COLUMN rows_without_key      bigint NOT NULL DEFAULT 0,
  ADD COLUMN repeated_deliveries   bigint NOT NULL DEFAULT 0,
  ADD COLUMN deliveries_without_id bigint NOT NULL DEFAULT 0,
  ADD COLUMN repeats_known_since   timestamptz,
  ADD COLUMN last_unchanged_at     timestamptz;

CREATE TABLE source_delivery_ids (
  data_source_id text   NOT NULL REFERENCES data_sources(id) ON DELETE CASCADE,
  id_hash        bytea  NOT NULL,
  n              bigint NOT NULL,
  PRIMARY KEY (data_source_id, id_hash),
  UNIQUE (data_source_id, n)
);

ALTER TABLE source_delivery_ids ENABLE ROW LEVEL SECURITY;
ALTER TABLE source_delivery_ids FORCE ROW LEVEL SECURITY;
CREATE POLICY source_delivery_ids_owner ON source_delivery_ids
  USING (EXISTS (SELECT 1 FROM data_sources ds WHERE ds.id = source_delivery_ids.data_source_id
                 AND ds.owner_id = current_setting('app.current_user_id')::uuid))
  WITH CHECK (EXISTS (SELECT 1 FROM data_sources ds WHERE ds.id = source_delivery_ids.data_source_id
                      AND ds.owner_id = current_setting('app.current_user_id')::uuid));

GRANT SELECT, INSERT, UPDATE, DELETE ON source_delivery_ids TO helio_privileged;
