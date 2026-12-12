import type { Output } from "../../pipelines/types/output";

export const defaultMeta = {
  createdBy: "system",
  createdAt: "2026-03-14T00:00:00Z",
  lastUpdated: "2026-03-14T00:00:00Z",
};

export function makeOutput(overrides: Partial<Output>): Output {
  return {
    id: "output-1",
    pipelineId: "pipe-1",
    ownerId: "user-1",
    name: "Throughput",
    kind: "chart",
    config: {},
    schema: [],
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
    ...overrides,
  };
}

export const pipelinesState = {
  items: [
    {
      id: "pipe-1",
      accessRole: "owner" as const,
      name: "Revenue Pipeline",
      roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Source" }],
      lastRunStatus: null,
      lastRunAt: null,
      lastRunRowCount: null,
    },
    {
      id: "pipe-2",
      accessRole: "owner" as const,
      name: "Signups Pipeline",
      roots: [{ id: "root-1", dataSourceId: "src-2", dataSourceName: "Source 2" }],
      lastRunStatus: null,
      lastRunAt: null,
      lastRunRowCount: null,
    },
  ],
  status: "succeeded" as const,
};

export const baseDashboardsState = {
  items: [
    {
      id: "dashboard-1",
      name: "Operations",
      meta: defaultMeta,
      appearance: { background: "transparent", gridBackground: "transparent" },
      layout: { lg: [], md: [], sm: [], xs: [] },
    },
  ],
  selectedDashboardId: "dashboard-1",
};
