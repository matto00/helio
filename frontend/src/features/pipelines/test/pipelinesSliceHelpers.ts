import type { PipelineSummary } from "../types/pipelineStep";

export const newPipeline = {
  id: "p-new",
  name: "New Pipeline",
  roots: [{ id: "root-1", dataSourceId: "ds-csv", dataSourceName: "CSV Source" }],
  lastRunStatus: null as null,
  lastRunAt: null,
  lastRunRowCount: null as null,
};

// ── Task 4.1 — fetchPipelineById thunk ───────────────────────────────────────

export const samplePipelineSummary: PipelineSummary = {
  id: "p-1",
  name: "Sales Pipeline",
  roots: [{ id: "root-1", dataSourceId: "ds-sales", dataSourceName: "Sales API" }],
  lastRunStatus: null,
  lastRunAt: null,
  lastRunRowCount: null,
};
