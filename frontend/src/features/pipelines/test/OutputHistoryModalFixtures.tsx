import type { HistoryPoint, OutputHistory } from "../../panels/history/outputHistoryService";
import type { ChartOverlay } from "../../panels/history/chartOverlay";
import type { Output } from "../types/output";

// ChartPanel loads echarts lazily; capture the overlay `ChartRenderer` is handed instead.
export const overlays: Array<ChartOverlay | null | undefined> = [];

export function makeOutput(overrides: Partial<Output> = {}): Output {
  return {
    id: "out-1",
    pipelineId: "pipe-1",
    ownerId: "u1",
    name: "Orders",
    kind: "table",
    config: {},
    schema: [],
    createdAt: "",
    updatedAt: "",
    ...overrides,
  };
}

export const NEW_AT = "2026-10-05T14:02:00Z";
export const OLD_AT = "2026-10-04T09:30:00Z";

export function point(
  id: string,
  capturedAt: string,
  overrides: Partial<HistoryPoint> = {},
  summary: HistoryPoint["summary"] = {},
): HistoryPoint {
  return {
    id,
    hasPayload: false,
    capturedAt,
    runId: `run-${id}`,
    triggerSource: "manual",
    rowCount: 2,
    summary: { v: 1, ...summary },
    ...overrides,
  };
}

export function history(points: HistoryPoint[]): OutputHistory {
  return {
    outputId: "out-1",
    compare: null,
    current: null,
    baseline: null,
    delta: null,
    pct: null,
    availableFrom: null,
    sparkline: [],
    points,
  };
}
