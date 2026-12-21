-- HEL-527: the `bigquery` source kind. `data_sources_source_type_check` (V106) lists the allowed kinds, so the new kind has to be added here.
-- V106's list plus 'bigquery' (never V49's, which still had 'static').
-- Rollback: delete the `bigquery` rows first, then re-add V106's constraint.
ALTER TABLE data_sources DROP CONSTRAINT IF EXISTS data_sources_source_type_check;
ALTER TABLE data_sources ADD CONSTRAINT data_sources_source_type_check
  CHECK (source_type IN ('rest_api', 'csv', 'dataset', 'sql', 'text', 'pdf', 'image', 'bigquery'));
