-- HEL-2276 (design D13): one version per saved table. Every write of a node's rows in node_snapshots gives it a new
-- version in the same transaction (NodeSnapshotVersions.raise), so an answer remembered about those rows can be told
-- apart from the current one on any backend instance. A uuid, not a counter: a version row made again must never repeat
-- an old value. No sequence, so the foreign key to pipelines is safe here although node_snapshots has none (V94/V98).
-- Rows of deleted steps and roots stay until the pipeline goes; they are tiny and nothing reads them as current.
--
-- Empty at creation: no data statement runs, so the forced policies cannot silently affect the migration.
-- RLS is shaped like node_snapshots (four policies on helio_can_access_pipeline). Writes run on the privileged pool
-- (BYPASSRLS), so the explicit GRANT to helio_privileged is load-bearing.

CREATE TABLE node_snapshot_versions (
  pipeline_id  TEXT NOT NULL REFERENCES pipelines(id) ON DELETE CASCADE,
  node_step_id TEXT NULL,
  root_id      TEXT NULL,
  version      UUID NOT NULL,
  CONSTRAINT node_snapshot_versions_one_node CHECK ((node_step_id IS NULL) <> (root_id IS NULL))
);

CREATE UNIQUE INDEX idx_node_snapshot_versions_step
  ON node_snapshot_versions (pipeline_id, node_step_id) WHERE node_step_id IS NOT NULL;

CREATE UNIQUE INDEX idx_node_snapshot_versions_root
  ON node_snapshot_versions (pipeline_id, root_id) WHERE root_id IS NOT NULL;

ALTER TABLE node_snapshot_versions ENABLE ROW LEVEL SECURITY;
ALTER TABLE node_snapshot_versions FORCE ROW LEVEL SECURITY;

CREATE POLICY node_snapshot_versions_select ON node_snapshot_versions
  FOR SELECT
  USING (helio_can_access_pipeline(pipeline_id));

CREATE POLICY node_snapshot_versions_insert ON node_snapshot_versions
  FOR INSERT
  WITH CHECK (helio_can_access_pipeline(pipeline_id));

CREATE POLICY node_snapshot_versions_update ON node_snapshot_versions
  FOR UPDATE
  USING (helio_can_access_pipeline(pipeline_id));

CREATE POLICY node_snapshot_versions_delete ON node_snapshot_versions
  FOR DELETE
  USING (helio_can_access_pipeline(pipeline_id));

GRANT SELECT, INSERT, UPDATE, DELETE ON node_snapshot_versions TO helio_privileged;
