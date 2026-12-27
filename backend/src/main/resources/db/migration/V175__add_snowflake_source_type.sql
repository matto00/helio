-- HEL-542: the `snowflake` source kind. Additive only, no data DML. The list is V170's plus `snowflake`; it is copied again from the newest
-- migration on main right before this merges.
--
-- Rollback: delete the `snowflake` rows of data_sources (their connector_credentials rows are named `snowflake:<sourceId>`) and re-add V170's
-- constraint.

ALTER TABLE data_sources DROP CONSTRAINT IF EXISTS data_sources_source_type_check;
ALTER TABLE data_sources ADD CONSTRAINT data_sources_source_type_check
  CHECK (source_type IN ('rest_api', 'csv', 'dataset', 'sql', 'text', 'pdf', 'image', 'bigquery', 'gcs', 's3', 'webhook', 'snowflake'));
