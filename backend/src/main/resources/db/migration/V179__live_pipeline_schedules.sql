-- HEL-2258: live schedules (an interval under 60 seconds). Additive only; no row is rewritten by an UPDATE here:
-- `pipelines` has forced row-level security, so a data UPDATE could silently change nothing.

-- `is_live` is derived, so it cannot drift from kind/expression. `ScheduleCadence.isLive` must accept the same strings.
ALTER TABLE pipeline_schedules
  ADD COLUMN is_live BOOLEAN NOT NULL GENERATED ALWAYS AS (kind = 'interval' AND expression ~ '^0*[1-5]?[0-9]s$') STORED,
  ADD COLUMN last_watched_at TIMESTAMPTZ,
  ADD COLUMN slowed_from     TEXT,
  ADD COLUMN slowed_reason   TEXT;

-- The tick's candidate query and the per-owner limit read only the enabled live rows.
CREATE INDEX pipeline_schedules_live_idx ON pipeline_schedules (pipeline_id) WHERE enabled AND is_live;

-- The largest number of rows any source read, step or result of the pipeline held (design.md D6). NULL = not recorded yet.
ALTER TABLE pipelines ADD COLUMN last_run_max_rows BIGINT;

ALTER TABLE pipeline_runs DROP CONSTRAINT pipeline_runs_trigger_source_check;
ALTER TABLE pipeline_runs ADD CONSTRAINT pipeline_runs_trigger_source_check
  CHECK (trigger_source IN ('manual', 'scheduled', 'external', 'auto-run', 'live'));

-- Saved rows are changed in place (design.md D14). With free space in the page the new version of a row stays there and
-- touches no index. A setting only: no row is moved and no reader or writer waits; old pages fill up by and by.
ALTER TABLE node_snapshots SET (fillfactor = 45);

-- The first UPDATE of saved rows; by name, like V174's SELECT and DELETE.
GRANT UPDATE ON node_snapshots TO helio_privileged;
