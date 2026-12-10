import type { Dashboard } from "../../dashboards/types/dashboard";
import type { ShelfDashboardContent } from "../hooks/useShelfContent";
import { metricChange, type MetricChange } from "./shelfContent";
import { thumbnailItemsInOrder } from "./shelfOrderItems";

export const KEY_NUMBERS_MAX = 6;

export interface KeyNumber {
  outputId: string;
  dashboardId: string;
  dashboardName: string;
  label: string;
  unit: string | null;
  change: MetricChange;
  /** Oldest-first headline values for the tiny sparkline (empty when fewer than two). */
  spark: number[];
}

/** Headline numbers from the shelf dashboards' metric panels, in shelf order then reading order, one per Output, at
 *  most `KEY_NUMBERS_MAX`. A metric with no stored value is skipped. */
export function collectKeyNumbers(
  dashboards: readonly Dashboard[],
  content: Readonly<Record<string, ShelfDashboardContent | "failed">>,
  max: number = KEY_NUMBERS_MAX,
): KeyNumber[] {
  const out: KeyNumber[] = [];
  const seen = new Set<string>();
  for (const dashboard of dashboards) {
    const entry = content[dashboard.id];
    if (entry === undefined || entry === "failed") continue;
    const panels = new Map(entry.panels.map((panel) => [panel.id, panel]));
    for (const item of thumbnailItemsInOrder(dashboard.layout)) {
      const panel = panels.get(item.panelId);
      if (panel?.type !== "output") continue;
      const output = entry.outputs[panel.config.outputId];
      if (output === undefined || output.kind !== "metric" || output.history === null) continue;
      if (seen.has(output.outputId)) continue;
      const change = metricChange(output.history);
      if (change === null) continue;
      seen.add(output.outputId);
      const spark = output.history.sparkline
        .map((point) => point.value)
        .filter((v): v is number => typeof v === "number" && Number.isFinite(v));
      out.push({
        outputId: output.outputId,
        dashboardId: dashboard.id,
        dashboardName: dashboard.name,
        label: panel.title.trim() !== "" ? panel.title : output.name,
        unit: output.unit,
        change,
        spark: spark.length >= 2 && Math.max(...spark) !== Math.min(...spark) ? spark : [],
      });
      if (out.length >= max) return out;
    }
  }
  return out;
}
