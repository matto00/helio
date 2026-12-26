-- HEL-604: the `webhook` source kind, the store of its delivered rows and its ingest token.
--
-- Additive only, no data DML. Both tables ENABLE and FORCE row-level security through the owning data_sources row (the dataset_rows_owner
-- shape), so the delivery write, which runs as the source's owner, is bound by it. The token hash lookup (authentication, before any user
-- exists), the engine read and the password reset run on the privileged pool, so helio_privileged is granted explicitly: default privileges
-- should cover it, and a missing grant would only show in production.
--
-- Rollback: delete the `webhook` rows of data_sources, drop both tables (their index goes with them), drop the columns
-- armed_by_delivery and not_before of pipeline_auto_run_debounce, re-add V169's constraint.

ALTER TABLE data_sources DROP CONSTRAINT IF EXISTS data_sources_source_type_check;
ALTER TABLE data_sources ADD CONSTRAINT data_sources_source_type_check
  CHECK (source_type IN ('rest_api', 'csv', 'dataset', 'sql', 'text', 'pdf', 'image', 'bigquery', 'gcs', 's3', 'webhook'));

-- One row per delivery: `rows` is the compact JSON array of the selected row objects, `text` because nothing queries inside it. Replace keeps
-- one; a later append mode inserts seq + 1.
CREATE TABLE webhook_payloads (
  id             uuid        PRIMARY KEY,
  data_source_id text        NOT NULL REFERENCES data_sources(id) ON DELETE CASCADE,
  seq            bigint      NOT NULL,
  received_at    timestamptz NOT NULL,
  row_count      int         NOT NULL,
  byte_count     int         NOT NULL,
  rows           text        NOT NULL,
  -- True once every pipeline reading the source was evaluated for an auto-run; a scheduler tick re-arms a delivery left false.
  run_armed      boolean     NOT NULL DEFAULT false,
  UNIQUE (data_source_id, seq)
);

CREATE INDEX webhook_payloads_unarmed_idx ON webhook_payloads (received_at) WHERE NOT run_armed;

-- A delivery arms the auto-run debounce row itself: `armed_by_delivery` says a delivery set the due time, `not_before` holds the
-- Retry-After of a guard rejection of such a row (a dataset write must not fire before it).
ALTER TABLE pipeline_auto_run_debounce
  ADD COLUMN armed_by_delivery boolean     NOT NULL DEFAULT false,
  ADD COLUMN not_before        timestamptz NULL;

-- At most one token per source, stored only as the SHA-256 of its value; it names a source and no user.
CREATE TABLE webhook_ingest_tokens (
  data_source_id text        PRIMARY KEY REFERENCES data_sources(id) ON DELETE CASCADE,
  token_hash     text        NOT NULL UNIQUE,
  created_at     timestamptz NOT NULL,
  last_used_at   timestamptz
);

ALTER TABLE webhook_payloads ENABLE ROW LEVEL SECURITY;
ALTER TABLE webhook_payloads FORCE ROW LEVEL SECURITY;
CREATE POLICY webhook_payloads_owner ON webhook_payloads
  USING (EXISTS (SELECT 1 FROM data_sources ds WHERE ds.id = webhook_payloads.data_source_id
                 AND ds.owner_id = current_setting('app.current_user_id')::uuid))
  WITH CHECK (EXISTS (SELECT 1 FROM data_sources ds WHERE ds.id = webhook_payloads.data_source_id
                      AND ds.owner_id = current_setting('app.current_user_id')::uuid));

ALTER TABLE webhook_ingest_tokens ENABLE ROW LEVEL SECURITY;
ALTER TABLE webhook_ingest_tokens FORCE ROW LEVEL SECURITY;
CREATE POLICY webhook_ingest_tokens_owner ON webhook_ingest_tokens
  USING (EXISTS (SELECT 1 FROM data_sources ds WHERE ds.id = webhook_ingest_tokens.data_source_id
                 AND ds.owner_id = current_setting('app.current_user_id')::uuid))
  WITH CHECK (EXISTS (SELECT 1 FROM data_sources ds WHERE ds.id = webhook_ingest_tokens.data_source_id
                      AND ds.owner_id = current_setting('app.current_user_id')::uuid));

GRANT SELECT, INSERT, UPDATE, DELETE ON webhook_payloads TO helio_privileged;
GRANT SELECT, INSERT, UPDATE, DELETE ON webhook_ingest_tokens TO helio_privileged;
