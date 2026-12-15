// Per-panel CRUD thunks for the HEL-909 `{ type, config }` wire shape.
//
// Extracted from `panelsSlice.ts` so the slice file stays under the
// file-size cap. The slice imports these thunks for `extraReducers` wiring;
// the thunks call back into the slice's action creators (e.g.
// `markDashboardPanelsStale`) via a small `panelsActions` re-export to
// avoid a literal cyclic import on the slice's `reducer` symbol.

import { createAsyncThunk } from "@reduxjs/toolkit";

import {
  createPanel as createPanelRequest,
  deletePanel as deletePanelRequest,
  duplicatePanel as duplicatePanelRequest,
  fetchPanels as fetchPanelsRequest,
  patchPanelOutputId as patchPanelOutputIdRequest,
  updatePanelAppearance as updatePanelAppearanceRequest,
  updatePanelTitle as updatePanelTitleRequest,
} from "../services/panelService";

import { applyPanelReadScopes } from "./applyPanelReadScopes";
import { clearRestoreMarkersExcept } from "./restoreMarkers";
import { isKnownNonOwnedDashboard } from "../../dashboards/state/dashboardAccess";
import { isRealDashboardId } from "../../dashboards/services/dashboardApiPath";

import type { RootState } from "../../../store/store";
import type { Panel, PanelAppearance, PanelConfig, PanelKind } from "../types/panel";

// Imported as a delayed reference to avoid cyclic-import issues on the
// slice's `reducer` symbol. The thunks only need the action creator
// `markDashboardPanelsStale` and the `fetchPanels` thunk itself — both are
// re-exported by the slice once it is constructed.
import { markDashboardPanelsStale } from "./panelActions";
import { LAYOUT_FLUSH_FAILED_MESSAGE, flushLayoutNow } from "./layoutFlushRegistry";
import { adoptPlacedLayouts } from "./panelPlacement";
import { fetchDashboards } from "../../dashboards/state/dashboardsThunks";
import { getSessionEpoch } from "../../../shared/session/sessionEpoch";

// The content-update and paged-rows thunk groups live in sibling modules (file-length split); every thunk
// stays importable from here.
export {
  updatePanelDivider,
  updatePanelForm,
  updatePanelImage,
  updatePanelMarkdownContent,
  updatePanelOutputControls,
  updatePanelsBatch,
  updatePanelTextContent,
} from "./panelContentThunks";
export { CROSS_FILTER_EQ_REJECTED, fetchPanelPage } from "./panelPageThunk";

export const fetchPanels = createAsyncThunk<
  Panel[],
  string,
  { state: RootState; rejectValue: string }
>(
  "panels/fetchPanels",
  async (dashboardId, { rejectWithValue, getState }) => {
    try {
      const panels = await fetchPanelsRequest(dashboardId);
      // HEL-1773: decide, before any card mounts, how this dashboard's Outputs are read (see `outputMetaCache`).
      const nonOwned = isKnownNonOwnedDashboard(getState(), dashboardId);
      applyPanelReadScopes(panels, dashboardId, nonOwned);
      // HEL-1783 D3b: a restore marker never outlives its restore -- fetching another dashboard's panels ends it.
      clearRestoreMarkersExcept(dashboardId);
      return panels;
    } catch {
      return rejectWithValue("Failed to load panels.");
    }
  },
  {
    condition: (dashboardId, { getState }) => {
      // HEL-2135 D2: a missing id never reaches the network; no pending/rejected action fires, so the panels already held
      // stay untouched. Reported once on the console (the original sighting of such a request was never reproduced).
      if (!isRealDashboardId(dashboardId)) {
        console.error(
          `fetchPanels refused: missing dashboard id (received ${JSON.stringify(dashboardId) ?? String(dashboardId)})`,
        );
        return false;
      }
      const { panels } = getState();
      if (panels.status === "loading" && panels.loadedDashboardId === dashboardId) {
        return false;
      }
      if (panels.status === "succeeded" && panels.loadedDashboardId === dashboardId) {
        return false;
      }
      return true;
    },
  },
);

export const createPanel = createAsyncThunk<
  Panel,
  {
    dashboardId: string;
    type: PanelKind;
    title?: string;
    outputId?: string;
    config?: PanelConfig;
  },
  { state: RootState; rejectValue: string }
>(
  "panels/createPanel",
  async (
    { dashboardId, type, title, outputId, config },
    { dispatch, getState, rejectWithValue },
  ) => {
    try {
      const startEpoch = getSessionEpoch();
      const createdPanel = await createPanelRequest(dashboardId, type, title, outputId, config);
      // HEL-1634: nothing below may touch the next user's state after a sign-out.
      if (startEpoch !== getSessionEpoch()) return createdPanel;
      // The server computes the placement (every kind, HEL-1260) and returns the item it stored in each
      // breakpoint; adopt those verbatim (see `panelPlacement.ts`).
      adoptPlacedLayouts(dispatch, getState, dashboardId, createdPanel);
      dispatch(markDashboardPanelsStale(dashboardId));
      await dispatch(fetchPanels(dashboardId));
      return createdPanel;
    } catch {
      return rejectWithValue("Failed to create panel.");
    }
  },
);

export const updatePanelTitle = createAsyncThunk<
  Panel,
  { panelId: string; title: string },
  { rejectValue: string }
>("panels/updatePanelTitle", async ({ panelId, title }, { rejectWithValue }) => {
  try {
    return await updatePanelTitleRequest(panelId, title);
  } catch {
    return rejectWithValue("Failed to update panel title.");
  }
});

/** "Swap output" (HEL-909 CR4) — PATCHes an existing panel's own `outputId`
 *  in place, preserving its position/size, then refetches the dashboard's
 *  panels so the sheet/grid reflect the new binding. `markDashboardPanelsStale`
 *  resets `panels.status` to `"idle"` first so `fetchPanels`'s own dedup
 *  `condition` doesn't skip the refetch (the dashboard is otherwise always
 *  already `"succeeded"` by the time a user reaches Swap output). */
export const swapPanelOutput = createAsyncThunk<
  Panel,
  { panelId: string; outputId: string; dashboardId: string },
  { state: RootState; rejectValue: string }
>(
  "panels/swapPanelOutput",
  async ({ panelId, outputId, dashboardId }, { dispatch, rejectWithValue }) => {
    try {
      const startEpoch = getSessionEpoch();
      const updated = await patchPanelOutputIdRequest(panelId, outputId);
      if (startEpoch !== getSessionEpoch()) return updated;
      dispatch(markDashboardPanelsStale(dashboardId));
      await dispatch(fetchPanels(dashboardId));
      return updated;
    } catch {
      return rejectWithValue("Failed to swap output.");
    }
  },
);

export const deletePanel = createAsyncThunk<
  string,
  { panelId: string; dashboardId: string },
  { state: RootState; rejectValue: string }
>(
  "panels/deletePanel",
  async ({ panelId, dashboardId }, { dispatch, getState, rejectWithValue }) => {
    try {
      const startEpoch = getSessionEpoch();
      const wasGroup = getState().panels.items.some((p) => p.id === panelId && p.type === "group");
      // HEL-2028: a group delete re-reads the layout from the server, so write a staged drag first and stop if it fails.
      if (wasGroup && (await flushLayoutNow()) === "failed") {
        return rejectWithValue(LAYOUT_FLUSH_FAILED_MESSAGE);
      }
      await deletePanelRequest(panelId);
      if (startEpoch !== getSessionEpoch()) return panelId;
      // HEL-2028: deleting a group returns its members to the grid server-side; re-read the layout and its version.
      if (wasGroup) await dispatch(fetchDashboards());
      dispatch(markDashboardPanelsStale(dashboardId));
      return panelId;
    } catch {
      return rejectWithValue("Failed to delete panel.");
    }
  },
);

export const duplicatePanel = createAsyncThunk<
  Panel,
  { panelId: string; dashboardId: string },
  { state: RootState; rejectValue: string }
>(
  "panels/duplicatePanel",
  async ({ panelId, dashboardId }, { dispatch, getState, rejectWithValue }) => {
    try {
      const startEpoch = getSessionEpoch();
      const created = await duplicatePanelRequest(panelId);
      if (startEpoch !== getSessionEpoch()) return created;
      adoptPlacedLayouts(dispatch, getState, dashboardId, created);
      dispatch(markDashboardPanelsStale(dashboardId));
      await dispatch(fetchPanels(dashboardId));
      return created;
    } catch {
      return rejectWithValue("Failed to duplicate panel.");
    }
  },
);

export const updatePanelAppearance = createAsyncThunk<
  Panel,
  { panelId: string; appearance: PanelAppearance },
  { rejectValue: string }
>("panels/updatePanelAppearance", async ({ panelId, appearance }, { rejectWithValue }) => {
  try {
    return await updatePanelAppearanceRequest(panelId, appearance);
  } catch {
    return rejectWithValue("Failed to update panel appearance.");
  }
});
