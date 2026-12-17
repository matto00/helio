import type { Panel } from "../types/panel";
import { isCompletePanelList } from "../services/panelListLimit";
import type { PanelsState } from "./panelsSliceState";

/** HEL-2171 D2: a staged title/appearance edit of a panel that no longer exists would ride in every later batch, and the
 *  server answers 404 for the whole batch when one id is unknown. A panel-list read is the one point where both change-set
 *  delete flows (the review page and the assistant conversation) learn a panel is gone, so it prunes. An entry is dropped
 *  only when ALL hold: the items held before this read belong to the dashboard that was read (the same test as
 *  `panelsMatchDashboard`, restated here because `panelsSlice` imports this module's caller); the panel was in those items
 *  (an edit staged on another dashboard is never touched); the read no longer returns it; and the read is complete (a full
 *  page may be a partial list). Call BEFORE `state.items` is replaced. */
export function dropPendingForVanishedPanels(
  state: PanelsState,
  dashboardId: string,
  fresh: readonly Panel[],
): void {
  if (state.items[0]?.dashboardId !== dashboardId || !isCompletePanelList(fresh)) return;
  const returned = new Set(fresh.map((panel) => panel.id));
  for (const panel of state.items) {
    if (!returned.has(panel.id)) delete state.pendingPanelUpdates[panel.id];
  }
}
