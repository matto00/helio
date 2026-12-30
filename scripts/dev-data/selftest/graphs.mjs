// Row graphs shared by the delete cases: everything that hangs from a dashboard, a pipeline or a data source.
import { id } from "./seeds.mjs";

const now = "2026-01-01T00:00:00Z";

/** A dashboard with a row in every table of the dashboard list. */
export function fullDashboard(seed, owner) {
  const dashboard = seed.dashboard(owner);
  seed.panel(dashboard, owner);
  seed.add("user_dashboard_zoom", { user_id: owner, dashboard_id: dashboard, zoom_level: 1 });
  seed.add("share_tokens", { dashboard_id: dashboard, user_id: owner, token_hash: id() });
  const folder = seed.add("dashboard_folders", { id: id(), owner_id: owner, name: id() });
  seed.add("dashboard_folder_assignments", {
    owner_id: owner,
    dashboard_id: dashboard,
    folder_id: folder,
  });
  return dashboard;
}

/** A pipeline with a row in every table of the pipeline list. */
export function fullPipeline(seed, owner) {
  const source = seed.source(owner);
  const pipeline = seed.pipeline(owner, [source]);
  const root = pipeline.roots[0];
  const step = seed.add("pipeline_steps", {
    id: id(),
    pipeline_id: pipeline.id,
    position: 0,
    op: "filter",
    config: "{}",
    root_id: root,
  });
  seed.add("pipeline_steps", {
    id: id(),
    pipeline_id: pipeline.id,
    position: 1,
    op: "limit",
    config: "{}",
    parent_step_id: step,
  });
  const run = seed.add("pipeline_runs", {
    id: id(),
    pipeline_id: pipeline.id,
    status: "succeeded",
    started_at: now,
  });
  seed.add("pipeline_run_assertions", {
    id: id(),
    run_id: run,
    step_id: step,
    kind: "k",
    severity: "info",
    passed: true,
  });
  seed.add("pipeline_schedules", {
    id: id(),
    pipeline_id: pipeline.id,
    kind: "cron",
    expression: "* * * * *",
    timezone: "UTC",
  });
  seed.add("pipeline_auto_run_debounce", { pipeline_id: pipeline.id, fire_at: now });
  seed.add("node_snapshot_versions", { pipeline_id: pipeline.id, root_id: root, version: id() });
  seed.add("binary_refs", {
    id: id(),
    row_index: 0,
    field_name: "f",
    storage_key: id(),
    mime_type: "text/plain",
    filename: "f",
    size_bytes: 1,
    pipeline_id: pipeline.id,
    root_id: root,
  });
  const payload = seed.add("node_payload_history", {
    id: id(),
    pipeline_id: pipeline.id,
    root_id: root,
    trigger_source: "manual",
    captured_at: now,
    row_count: 0,
    byte_size: 0,
    rows: "[]",
  });
  const output = seed.output(pipeline, owner);
  seed.add("output_snapshot_history", {
    id: id(),
    output_id: output,
    pipeline_id: pipeline.id,
    trigger_source: "manual",
    captured_at: now,
    row_count: 0,
    summary: "{}",
    payload_id: payload,
  });
  seed.add("output_insights", {
    output_id: output,
    pipeline_id: pipeline.id,
    trigger: "manual",
    status: "failed",
  });
  const folder = seed.add("resource_folders", {
    id: id(),
    owner_id: owner,
    kind: "pipeline",
    name: id(),
  });
  seed.add("resource_folder_assignments", {
    owner_id: owner,
    kind: "pipeline",
    folder_id: folder,
    pipeline_id: pipeline.id,
  });
  seed.alert(output, owner);
  return { pipeline, source, output };
}

export function fullSource(seed, owner) {
  const source = seed.source(owner);
  seed.datasetRow(source);
  const folder = seed.add("resource_folders", {
    id: id(),
    owner_id: owner,
    kind: "source",
    name: id(),
  });
  seed.add("resource_folder_assignments", {
    owner_id: owner,
    kind: "source",
    folder_id: folder,
    data_source_id: source,
  });
  return source;
}
