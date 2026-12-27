-- HEL-542: the `snowflake` source kind. Additive only, no data DML. The list is V171's (HEL-2257, `twitch`) plus `snowflake`, V171 being the
-- newest migration on main that sets it.
--
-- Rollback: delete the `snowflake` rows of data_sources (their connector_credentials rows are named `snowflake:<sourceId>`) and re-add V171's
-- constraint.

ALTER TABLE data_sources DROP CONSTRAINT IF EXISTS data_sources_source_type_check;
ALTER TABLE data_sources ADD CONSTRAINT data_sources_source_type_check
  CHECK (source_type IN ('rest_api', 'csv', 'dataset', 'sql', 'text', 'pdf', 'image', 'bigquery', 'gcs', 's3', 'webhook', 'twitch', 'snowflake'));
