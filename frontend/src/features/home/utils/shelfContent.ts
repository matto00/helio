import type { OutputHistory } from "../../panels/history/outputHistoryService";
import type { OutputSchemaField } from "../../pipelines/types/output";

// Pure reads over an Output's stored history (`GET /api/outputs/:id/history`),
// shared by the key numbers strip and the recently changed feed.

/** How a change was measured: the Output's own `config.compare` window, or the previous recorded run when none is set. */
export type ChangeWindow = "previous_run" | "day" | "week" | "month" | "custom";

export interface MetricChange {
  value: number;
  /** Percent units (4.2 is +4.2%); `null` when the baseline is 0 or missing. */
  pct: number | null;
  /** Absolute change; `null` when there is no baseline. */
  delta: number | null;
  window: ChangeWindow;
  /** True when the server resolved the baseline (`delta`/`pct` from the response), false when derived here from the
   *  previous recorded run. */
  fromServer: boolean;
}

export function compareWindow(compare: string | null): ChangeWindow {
  if (compare === "1d") return "day";
  if (compare === "7d") return "week";
  if (compare === "30d") return "month";
  if (compare !== null && compare.startsWith("custom:")) return "custom";
  return "previous_run";
}

function finite(value: number | null | undefined): value is number {
  return typeof value === "number" && Number.isFinite(value);
}

/** The headline metric and its change. Uses the server's `delta`/`pct` when the Output configures a compare window;
 *  otherwise the change from the previous recorded run (`points[1]`), derived here. `null` for a non-metric Output
 *  (no headline value). */
export function metricChange(history: OutputHistory): MetricChange | null {
  const value = history.current?.value;
  if (!finite(value)) return null;
  if (history.compare !== null && finite(history.delta)) {
    return {
      value,
      delta: history.delta,
      pct: finite(history.pct) ? history.pct : null,
      window: compareWindow(history.compare),
      fromServer: true,
    };
  }
  const previous = history.points[1]?.summary.metric?.value;
  if (!finite(previous)) {
    return { value, delta: null, pct: null, window: "previous_run", fromServer: false };
  }
  const delta = value - previous;
  return {
    value,
    delta,
    pct: previous === 0 ? null : (delta / Math.abs(previous)) * 100,
    window: "previous_run",
    fromServer: false,
  };
}

/** Values in time order, oldest first, for "new high / new low". A stored chart series counts only when its x field is a
 *  `timestamp` in the Output's schema: a chart can store `mode: "rows"` for a bar-per-region series too (the mode says
 *  how the series was reduced, not what x is), so the x field's declared type is what tells a time series from a
 *  categorical one. No series: the headline sparkline, which is ordered by capture time. */
export function timeOrderedValues(
  history: OutputHistory,
  schema: readonly OutputSchemaField[],
): number[] {
  const series = history.current?.series;
  if (series !== undefined && series !== null) {
    const xType = schema.find((field) => field.name === series.x)?.type;
    if (xType !== "timestamp") return [];
    return series.points.map((point) => point[1]).filter(finite);
  }
  return history.sparkline.map((point) => point.value).filter(finite);
}

/** Whether the newest value is strictly above every earlier one (`high`) or strictly below (`low`). Needs at least
 *  four values, so a two-run history never reads as a record. */
export function newExtreme(values: readonly number[]): "high" | "low" | null {
  if (values.length < 4) return null;
  const latest = values[values.length - 1];
  const earlier = values.slice(0, -1);
  if (latest > Math.max(...earlier)) return "high";
  if (latest < Math.min(...earlier)) return "low";
  return null;
}
