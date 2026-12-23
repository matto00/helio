-- HEL-564: the `gcs` source kind. `data_sources_source_type_check` (V167) lists the allowed kinds, so the new kind has to be added here.
-- V167's list plus 'gcs' (every existing value kept).
-- Rollback: delete the `gcs` rows first, then re-add V167's constraint.
ALTER TABLE data_sources DROP CONSTRAINT IF EXISTS data_sources_source_type_check;
ALTER TABLE data_sources ADD CONSTRAINT data_sources_source_type_check
  CHECK (source_type IN ('rest_api', 'csv', 'dataset', 'sql', 'text', 'pdf', 'image', 'bigquery', 'gcs'));
