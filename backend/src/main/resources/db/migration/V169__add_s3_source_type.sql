-- HEL-568: the `s3` source kind. `data_sources_source_type_check` (V168) lists the allowed kinds, so the new kind has to be added here.
-- V168's list plus 's3' (every existing value kept).
-- Rollback: delete the `s3` rows first, then re-add V168's constraint.
ALTER TABLE data_sources DROP CONSTRAINT IF EXISTS data_sources_source_type_check;
ALTER TABLE data_sources ADD CONSTRAINT data_sources_source_type_check
  CHECK (source_type IN ('rest_api', 'csv', 'dataset', 'sql', 'text', 'pdf', 'image', 'bigquery', 'gcs', 's3'));
