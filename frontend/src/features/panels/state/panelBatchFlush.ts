import type { ThunkAction, UnknownAction } from "@reduxjs/toolkit";

import type { RootState } from "../../../store/store";
import { fetchPanels as fetchPanelsRequest } from "../services/panelService";
import { isCompletePanelList } from "../services/panelListLimit";
import type { PanelUpdateFields } from "../types/panel";
import {
  buildBatchRequest,
  clearSentPendingPanelUpdates,
  dropPendingPanelUpdates,
  panelsMatchDashboard,
  updatePanelsBatch,
} from "./panelsSlice";

type PanelBatchFlush = ThunkAction<Promise<void>, RootState, unknown, UnknownAction>;

/**
 * HEL-2171: sends the staged panel edits as one batch for the grid of `dashboardId`.
 *
 * Success clears only what was sent (HEL-1575 4.5(5)). A failure keeps every edit and the next tick retries. A 404 means the
 * server did not know one of the ids (another client deleted that panel) and wrote nothing for the whole batch, so one dead id
 * would block every save. That one case reads the panel list of the SENT dashboard once (through the service, not
 * `fetchPanels`, so the grid neither goes to `loading` nor remounts) and drops the edits of ids that were in that
 * dashboard's loaded items WHEN THE BATCH WENT OUT and are absent from a complete fresh read. A failed or partial read, or a
 * 404 that names nothing missing, drops nothing: the failure stays visible and no loop starts. The rejected payload (the
 * toast text) is unchanged, so that 404 save still shows "Failed to save panel changes." once.
 */
export function flushPanelBatch(
  dashboardId: string,
  pending: Record<string, PanelUpdateFields>,
): PanelBatchFlush {
  return async (dispatch, getState) => {
    const { items } = getState().panels;
    const loadedIds = new Set(items.map((panel) => panel.id));
    const sentAndLoaded = panelsMatchDashboard(items, dashboardId)
      ? Object.keys(pending).filter((id) => loadedIds.has(id))
      : [];

    const result = await dispatch(updatePanelsBatch(buildBatchRequest(pending)));
    if (updatePanelsBatch.fulfilled.match(result)) {
      dispatch(clearSentPendingPanelUpdates(pending));
      return;
    }
    if (result.meta.httpStatus !== 404 || sentAndLoaded.length === 0) return;

    let fresh;
    try {
      fresh = await fetchPanelsRequest(dashboardId);
    } catch {
      return;
    }
    if (!isCompletePanelList(fresh)) return;
    const returned = new Set(fresh.map((panel) => panel.id));
    const gone = sentAndLoaded.filter((id) => !returned.has(id));
    if (gone.length > 0) dispatch(dropPendingPanelUpdates(gone));
  };
}
