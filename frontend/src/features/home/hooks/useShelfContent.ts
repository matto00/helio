import { useEffect, useMemo, useRef, useState } from "react";

import { fetchOutputMeta } from "../../panels/state/outputMetaCache";
import { fetchOutputHistory, type OutputHistory } from "../../panels/history/outputHistoryService";
import { fetchPanels } from "../../panels/services/panelService";
import type { OutputSchemaField } from "../../pipelines/types/output";
import type { Panel } from "../../panels/types/panel";
import type { Dashboard } from "../../dashboards/types/dashboard";
import { thumbnailItemsInOrder } from "../utils/shelfOrderItems";

// The real content behind the shelf cards: each shelf dashboard's panels
// (`GET /api/dashboards/:id/panels`), and for its Output panels the Output (`GET /api/outputs/:id`, through the
// shared meta cache) and, for metric and chart Outputs, their stored history (`GET /api/outputs/:id/history`).
// Fetched lazily after the page paints, a few requests at a time, never awaited by the page. A failure leaves that
// dashboard (or Output) without content, and the card keeps today's layout skeleton.

/** Output panels read per dashboard: bounds the requests one Home visit makes (the API is rate limited per user). */
const MAX_OUTPUTS_PER_DASHBOARD = 6;
const CONCURRENCY = 3;

export interface ShelfOutput {
  outputId: string;
  name: string;
  kind: string;
  unit: string | null;
  /** The Output's declared fields: they tell a time series (x is a `timestamp`) from a categorical one. */
  schema: OutputSchemaField[];
  history: OutputHistory | null;
}

export interface ShelfDashboardContent {
  panels: Panel[];
  outputs: Record<string, ShelfOutput>;
}

export interface ShelfContentState {
  /** `idle` before the first request, `loading` while any dashboard is pending, `ready` once all settled. */
  status: "idle" | "loading" | "ready";
  /** Absent while pending; `"failed"` when the panel list could not be read. */
  byDashboard: Record<string, ShelfDashboardContent | "failed">;
}

const IDLE: ShelfContentState = { status: "idle", byDashboard: {} };

async function pool<T>(items: readonly T[], size: number, work: (item: T) => Promise<void>) {
  let next = 0;
  const lane = async () => {
    while (next < items.length) {
      const item = items[next++];
      await work(item);
    }
  };
  await Promise.all(Array.from({ length: Math.min(size, items.length) }, lane));
}

/** Panel ids in reading order (the lg layout's top-left first), so the cap keeps the headline panels. */
function readingOrder(dashboard: Dashboard): string[] {
  return thumbnailItemsInOrder(dashboard.layout).map((item) => item.panelId);
}

export function useShelfContent(
  dashboards: readonly Dashboard[],
  enabled: boolean,
  /** HEL-2043: bumped when an apply or an Undo may have changed what the shelf shows; the content is read again, in place. */
  refreshTick = 0,
): ShelfContentState {
  const [state, setState] = useState<ShelfContentState>(IDLE);
  // In-flight and settled reads of this page visit, so a StrictMode remount or a second consumer repeats no request.
  const historyReads = useRef(new Map<string, Promise<OutputHistory | null>>());
  const panelReads = useRef(new Map<string, Promise<Panel[] | null>>());
  const key = useMemo(() => dashboards.map((d) => d.id).join(","), [dashboards]);
  const latest = useRef(dashboards);
  useEffect(() => {
    latest.current = dashboards;
  });

  const seenTick = useRef(refreshTick);
  const statusRef = useRef(state.status);
  useEffect(() => {
    statusRef.current = state.status;
  });
  useEffect(() => {
    if (!enabled || key === "") return;
    let cancelled = false;
    // A re-read after an apply forgets the reads of this visit. When the shelf is already shown it keeps what is shown (no loading
    // state); when the apply lands during the FIRST load the read simply starts over, with the normal progressive loading.
    const tickChanged = seenTick.current !== refreshTick;
    const isReload = tickChanged && statusRef.current === "ready";
    if (tickChanged) {
      seenTick.current = refreshTick;
      historyReads.current.clear();
      panelReads.current.clear();
    }
    const targets = latest.current;

    const readHistory = (outputId: string) => {
      let read = historyReads.current.get(outputId);
      if (read === undefined) {
        read = fetchOutputHistory(outputId, { limit: 30 }).catch(() => null);
        historyReads.current.set(outputId, read);
      }
      return read;
    };
    const readPanels = (dashboardId: string) => {
      let read = panelReads.current.get(dashboardId);
      if (read === undefined) {
        read = fetchPanels(dashboardId).catch(() => null);
        panelReads.current.set(dashboardId, read);
      }
      return read;
    };
    const publish = (id: string, value: ShelfDashboardContent | "failed") => {
      if (cancelled) return;
      setState((current) => ({
        status: isReload ? current.status : "loading",
        byDashboard: { ...current.byDashboard, [id]: value },
      }));
    };

    // Deferred a frame so the page's own first paint is never behind this.
    const timer = window.setTimeout(() => {
      if (!cancelled && !isReload) setState((current) => ({ ...current, status: "loading" }));
      void pool(targets, 2, async (dashboard) => {
        const panels = await readPanels(dashboard.id);
        if (panels === null) {
          publish(dashboard.id, "failed");
          return;
        }
        const byId = new Map(panels.map((panel) => [panel.id, panel]));
        const outputIds: string[] = [];
        for (const panelId of readingOrder(dashboard)) {
          const panel = byId.get(panelId);
          if (panel?.type !== "output" || panel.outputAccess === "removed") continue;
          if (!outputIds.includes(panel.config.outputId)) outputIds.push(panel.config.outputId);
        }
        const outputs: Record<string, ShelfOutput> = {};
        // Panels first: image and text panels show as soon as the list arrives.
        // A re-read replaces the dashboard's content once, whole: a half-filled shelf in between would blink the key numbers out.
        if (!isReload) publish(dashboard.id, { panels, outputs: {} });
        await pool(outputIds.slice(0, MAX_OUTPUTS_PER_DASHBOARD), CONCURRENCY, async (outputId) => {
          try {
            const output = await fetchOutputMeta(outputId);
            const history =
              output.kind === "metric" || output.kind === "chart"
                ? await readHistory(outputId)
                : null;
            const unit = output.config.unit;
            outputs[outputId] = {
              outputId,
              name: output.name,
              kind: output.kind,
              unit: typeof unit === "string" && unit !== "" ? unit : null,
              schema: output.schema,
              history,
            };
            if (!isReload) publish(dashboard.id, { panels, outputs: { ...outputs } });
          } catch {
            // This Output stays a soft block.
          }
        });
        if (isReload) publish(dashboard.id, { panels, outputs });
      }).then(() => {
        if (!cancelled) setState((current) => ({ ...current, status: "ready" }));
      });
    }, 0);

    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [enabled, key, refreshTick]);

  return enabled ? state : IDLE;
}
