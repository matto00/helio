import { useEffect, useMemo, useState } from "react";

import { fetchDashboardChanges } from "../../dashboards/tabs/dashboardChangesService";
import type { DashboardChange } from "../../dashboards/tabs/tabTypes";
import type { Dashboard } from "../../dashboards/types/dashboard";
import { thumbnailItemsInOrder } from "../utils/shelfOrderItems";
import {
  deriveRecentChanges,
  type RecentChange,
  type RecentExtremeSource,
} from "../utils/recentChanges";
import { timeOrderedValues, newExtreme } from "../utils/shelfContent";
import type { ShelfContentState } from "./useShelfContent";

// One request of its own: `GET /api/dashboard-changes?ids=` for the shelf
// dashboards (at most four). History comes from the shelf content already read. A failure just drops those entries.

/** Output panels' newest-value extremes across the shelf dashboards, from the stored history. */
export function extremeSources(
  dashboards: readonly Dashboard[],
  content: ShelfContentState["byDashboard"],
): RecentExtremeSource[] {
  const out: RecentExtremeSource[] = [];
  for (const dashboard of dashboards) {
    const entry = content[dashboard.id];
    if (entry === undefined || entry === "failed") continue;
    const panels = new Map(entry.panels.map((panel) => [panel.id, panel]));
    const done = new Set<string>();
    for (const item of thumbnailItemsInOrder(dashboard.layout)) {
      const panel = panels.get(item.panelId);
      if (panel?.type !== "output") continue;
      const output = entry.outputs[panel.config.outputId];
      if (output?.history == null || done.has(output.outputId)) continue;
      done.add(output.outputId);
      const captured = output.history.current?.capturedAt;
      out.push({
        dashboardId: dashboard.id,
        name: panel.title.trim() !== "" ? panel.title : output.name,
        extreme: newExtreme(timeOrderedValues(output.history, output.schema)),
        at: captured === undefined ? null : Date.parse(captured),
      });
    }
  }
  return out;
}

export function useRecentChanges(
  dashboards: readonly Dashboard[],
  content: ShelfContentState,
  now: number,
): RecentChange[] {
  const [changes, setChanges] = useState<DashboardChange[]>([]);
  const ids = useMemo(() => dashboards.map((d) => d.id), [dashboards]);
  const key = ids.join(",");

  useEffect(() => {
    if (key === "") return;
    let cancelled = false;
    void fetchDashboardChanges(key.split(","))
      .then((result) => {
        if (!cancelled) setChanges(result.items);
      })
      .catch(() => {
        if (!cancelled) setChanges([]);
      });
    return () => {
      cancelled = true;
    };
  }, [key]);

  return useMemo(() => {
    const byId = new Map(changes.map((change) => [change.dashboardId, change]));
    return deriveRecentChanges({
      now,
      extremes: extremeSources(dashboards, content.byDashboard),
      dashboards: dashboards.map((dashboard) => ({
        id: dashboard.id,
        name: dashboard.name,
        lastUpdated: dashboard.meta.lastUpdated,
        contentUpdatedAt: byId.get(dashboard.id)?.contentUpdatedAt ?? null,
        dataUpdatedAt: byId.get(dashboard.id)?.dataUpdatedAt ?? null,
      })),
    });
  }, [changes, dashboards, content.byDashboard, now]);
}
