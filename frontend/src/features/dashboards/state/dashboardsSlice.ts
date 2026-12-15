import { createAsyncThunk, createSlice, type PayloadAction } from "@reduxjs/toolkit";
import { isAxiosError } from "axios";
import {
  fetchDashboards as fetchDashboardsRequest,
  updateDashboardLayout as updateDashboardLayoutRequest,
} from "../services/dashboardService";
import { areDashboardLayoutsEqual } from "./dashboardLayout";
import {
  dashboardFromConflict,
  isLayoutConflict,
  LAYOUT_CONFLICT_MESSAGE,
  rebaseLayoutPatch,
} from "./layoutConflict";
import type { RootState } from "../../../store/store";
import type { Dashboard, DashboardLayout } from "../types/dashboard";
import { dispatchIfSameSession, getSessionEpoch } from "../../../shared/session/sessionEpoch";
import {
  getMostRecentDashboardId,
  keepLocalLayout,
  realDashboards,
  realIdOrNull,
  upsertDashboardById,
  withKnownFlag,
} from "./dashboardsSliceHelpers";
import {
  applyProposal,
  createDashboard,
  deleteDashboard,
  duplicateDashboard,
  exportDashboard,
  fetchDashboards,
  importDashboard,
  renameDashboard,
  repairDashboardLayout,
  updateDashboardAppearance,
} from "./dashboardsThunks";

export {
  applyProposal,
  createDashboard,
  deleteDashboard,
  duplicateDashboard,
  exportDashboard,
  fetchDashboards,
  importDashboard,
  renameDashboard,
  repairDashboardLayout,
  updateDashboardAppearance,
};

interface DashboardsState {
  items: Dashboard[];
  selectedDashboardId: string | null;
  status: "idle" | "loading" | "succeeded" | "failed";
  error: string | null;
  hasPendingLayout: boolean;
  /** HEL-1584 D11a -- incremented by every successful `updateDashboardLayout`; the save-state check watches it (with
   *  `panelsSlice.panelSaveSeq`) so it appears for a real save and not for an undo back to the saved layout. Optional so a
   *  state literal built before it still type-checks; readers default to 0. */
  layoutSaveSeq?: number;
}

const initialState: DashboardsState = {
  items: [],
  selectedDashboardId: null,
  status: "idle",
  error: null,
  hasPendingLayout: false,
  layoutSaveSeq: 0,
};

// The slices the layout-save rejection copy reads (a narrow state so a store of just these two can dispatch it).
type LayoutSaveState = Pick<RootState, "dashboards" | "panels">;

const LAYOUT_SAVE_FAILED_MESSAGE = "Failed to save dashboard layout.";

function isBadRequest(err: unknown): boolean {
  return isAxiosError(err) && err.response?.status === 400;
}

// HEL-1527: true when the re-synced server layout holds a panel id this tab has not loaded. Only meaningful
// when the panel list is loaded for THIS dashboard and did not fail: `fetchPanels.pending` keeps
// `loadedDashboardId` through the refetch gap, `markDashboardPanelsStale` nulls it, and `fetchPanels.rejected`
// empties `items` but keeps `loadedDashboardId` (hence the `status` check).
function layoutNamesUnloadedPanel(state: LayoutSaveState, dashboardId: string): boolean {
  const { panels } = state;
  if (panels.loadedDashboardId !== dashboardId || panels.status === "failed") return false;
  const layout = state.dashboards.items.find((d) => d.id === dashboardId)?.layout;
  if (!layout) return false;
  const known = new Set(panels.items.map((p) => p.id));
  return [...layout.lg, ...layout.md, ...layout.sm, ...layout.xs].some(
    (item) => !known.has(item.panelId),
  );
}

/**
 * `layout` is the PATCH body (changed breakpoints only). `sentLayout` (HEL-1230) is the full authored
 * layout that PATCH represents; it never goes on the wire. The fulfilled reducer compares it with the
 * layout in the store at response time to tell whether the user edited while the request was in flight.
 *
 * HEL-1457: `baseLayout` / `baseVersion` are the server layout this save was derived from and its
 * `layoutVersion`; the version goes on the wire as `expectedLayoutVersion`. On a 409 the save is rebased onto
 * the dashboard the 409 carries (`rebaseLayoutPatch`) and retried once; the fulfilled action's
 * `meta.rebased` says that happened. An invalid rebase or a second 409 shows the fresh server layout and
 * rejects with a message that says the change was not saved.
 */
export const updateDashboardLayout = createAsyncThunk<
  Dashboard,
  {
    dashboardId: string;
    layout: Partial<DashboardLayout>;
    sentLayout: DashboardLayout;
    baseLayout?: DashboardLayout;
    baseVersion?: number;
  },
  { state: LayoutSaveState; rejectValue: string; fulfilledMeta: { rebased: boolean } }
>(
  "dashboards/updateDashboardLayout",
  async (
    { dashboardId, layout, baseLayout, baseVersion },
    { dispatch, getState, rejectWithValue, fulfillWithValue },
  ) => {
    const startEpoch = getSessionEpoch();
    const showServerLayout = async (known: Dashboard | null): Promise<boolean> => {
      // The dashboard is re-read so the store's authored layout converges on what the server holds. Upserted
      // by id, so a concurrent list fetch that already placed this dashboard is replaced, not duplicated.
      try {
        const fresh = known ?? (await fetchDashboardsRequest()).find((d) => d.id === dashboardId);
        if (!fresh) return false;
        // HEL-1634: never upsert a previous session's dashboard into the next user's list.
        dispatchIfSameSession(
          dispatch,
          startEpoch,
          dashboardsSlice.actions.dashboardUpserted(fresh),
        );
        return true;
      } catch {
        // The failed save is still reported by the caller; the next successful fetch re-syncs.
        return false;
      }
    };
    // HEL-1527: the toast never shows the server's developer-facing text (it quotes raw panel ids). A 400 whose
    // re-synced layout names a panel this tab has not loaded gets the "changed elsewhere" copy; anything else
    // gets the generic copy.
    const rejectionCopy = (err: unknown, resynced: boolean): string =>
      isBadRequest(err) && resynced && layoutNamesUnloadedPanel(getState(), dashboardId)
        ? LAYOUT_CONFLICT_MESSAGE
        : LAYOUT_SAVE_FAILED_MESSAGE;
    try {
      return fulfillWithValue(
        await updateDashboardLayoutRequest(dashboardId, layout, baseVersion),
        {
          rebased: false,
        },
      );
    } catch (err) {
      if (!isLayoutConflict(err)) {
        // HEL-1071: a rejected layout save is not silent: it re-syncs and toasts (copy per `rejectionCopy`).
        const resynced = await showServerLayout(null);
        return rejectWithValue(rejectionCopy(err, resynced));
      }
      let current = dashboardFromConflict(err);
      if (!current) {
        try {
          current = (await fetchDashboardsRequest()).find((d) => d.id === dashboardId) ?? null;
        } catch {
          current = null;
        }
      }
      const rebased =
        current && baseLayout ? rebaseLayoutPatch(layout, baseLayout, current.layout) : null;
      if (!current || !rebased) {
        await showServerLayout(current);
        return rejectWithValue(LAYOUT_CONFLICT_MESSAGE);
      }
      try {
        return fulfillWithValue(
          await updateDashboardLayoutRequest(dashboardId, rebased, current.layoutVersion),
          { rebased: true },
        );
      } catch (retryErr) {
        const conflict = isLayoutConflict(retryErr);
        const resynced = await showServerLayout(
          conflict ? (dashboardFromConflict(retryErr) ?? current) : null,
        );
        return rejectWithValue(
          conflict ? LAYOUT_CONFLICT_MESSAGE : rejectionCopy(retryErr, resynced),
        );
      }
    }
  },
);

const dashboardsSlice = createSlice({
  name: "dashboards",
  initialState,
  reducers: {
    setSelectedDashboardId(state, action: PayloadAction<string | null>) {
      state.selectedDashboardId = realIdOrNull(action.payload);
    },
    setDashboardLayoutLocally(
      state,
      action: PayloadAction<{
        dashboardId: string;
        layout: DashboardLayout;
        /** HEL-1525: the version a own panel create/duplicate response reported. Adopted into the store only when
         *  it is exactly the store's version + 1 AND the layout grew in every breakpoint: then the server layout
         *  at that version is the layout this one was derived from plus exactly the placement, so the store's
         *  (layout, layoutVersion) pair stays valid (I1). Any other value changes the layout only. */
        placedLayoutVersion?: number;
      }>,
    ) {
      const { dashboardId, layout, placedLayoutVersion } = action.payload;
      const dashboard = state.items.find((d) => d.id === dashboardId);
      if (dashboard) {
        const appendedEverywhere = (["lg", "md", "sm", "xs"] as const).every(
          (bp) => layout[bp].length > dashboard.layout[bp].length,
        );
        if (
          placedLayoutVersion !== undefined &&
          dashboard.layoutVersion !== undefined &&
          placedLayoutVersion === dashboard.layoutVersion + 1 &&
          appendedEverywhere
        ) {
          dashboard.layoutVersion = placedLayoutVersion;
        }
        dashboard.layout = layout;
      }
    },
    /** HEL-2028: adopts the layout AND version a group write stored (the `dashboardLayout` echo of a group create or
     *  members PATCH). Unlike a placement extension this layout may shrink or keep its length (members leave or
     *  return to the grid), so the version is taken as is. The caller flushed any staged layout first, so the store
     *  and the server agreed on the version just before the write that produced this echo. */
    dashboardLayoutAdopted(
      state,
      action: PayloadAction<{
        dashboardId: string;
        layout: DashboardLayout;
        layoutVersion: number;
      }>,
    ) {
      const { dashboardId, layout, layoutVersion } = action.payload;
      const dashboard = state.items.find((d) => d.id === dashboardId);
      if (dashboard) {
        dashboard.layout = layout;
        dashboard.layoutVersion = layoutVersion;
      }
    },
    /** HEL-1646: record whether the dashboard's settled panels include a pipeline-fed one. Dispatched by `PanelList`
     *  only once the panels are known for that dashboard, so the flag the skeleton reads stays current after
     *  in-session panel adds and deletes. */
    dashboardPipelineFedObserved(
      state,
      action: PayloadAction<{ dashboardId: string; value: boolean }>,
    ) {
      const dashboard = state.items.find((d) => d.id === action.payload.dashboardId);
      if (dashboard) dashboard.hasPipelineFedPanels = action.payload.value;
    },
    setLayoutPending(state, action: PayloadAction<boolean>) {
      state.hasPendingLayout = action.payload;
    },
    /** Merge an externally-mutated `Dashboard` (a full response object, not a
     *  partial patch) into `items` — replaces an existing entry by id, or
     *  appends when new. Mirrors `renameDashboard.fulfilled`'s exact
     *  full-object-replace shape; used by `patchSetsSlice.applyPatchSet`
     *  (HEL-408) to keep this slice in sync with a dashboard edit applied
     *  through the patch-set path, which has no dedicated thunk of its own
     *  to hang an `extraReducers` case off of. */
    dashboardUpserted(state, action: PayloadAction<Dashboard>) {
      upsertDashboardById(state.items, action.payload);
    },
    /** Remove a dashboard deleted through a path with no dedicated thunk of
     *  its own (HEL-408's patch-set apply) — mirrors `deleteDashboard.
     *  fulfilled`'s exact filter + reselect body. */
    dashboardRemoved(state, action: PayloadAction<string>) {
      state.items = state.items.filter((d) => d.id !== action.payload);
      if (state.selectedDashboardId === action.payload) {
        state.selectedDashboardId = getMostRecentDashboardId(state.items);
      }
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(fetchDashboards.pending, (state) => {
        state.status = "loading";
        state.error = null;
      })
      .addCase(fetchDashboards.fulfilled, (state, action) => {
        state.items = realDashboards(action.payload);
        state.status = "succeeded";
        state.error = null;

        if (action.payload.length === 0) {
          state.selectedDashboardId = null;
          return;
        }

        const selectedExists = action.payload.some(
          (dashboard) => dashboard.id === state.selectedDashboardId,
        );
        if (selectedExists) return;
        // HEL-1624: straight to the load target (deep link, saved active tab, ...), never via the landing default first.
        state.selectedDashboardId = realIdOrNull(
          action.meta?.loadTarget !== undefined
            ? action.meta.loadTarget
            : getMostRecentDashboardId(action.payload),
        );
      })
      .addCase(fetchDashboards.rejected, (state, action) => {
        state.status = "failed";
        state.error = action.payload ?? "Failed to load dashboards.";
      })
      .addCase(updateDashboardAppearance.fulfilled, (state, action) => {
        state.items = state.items.map((dashboard) =>
          dashboard.id === action.payload.id ? withKnownFlag(dashboard, action.payload) : dashboard,
        );
      })
      .addCase(updateDashboardLayout.fulfilled, (state, action) => {
        // HEL-1230 (D5): a response never overwrites a NEWER local layout. If the store's layout still
        // equals what was sent, adopt the server's layout and clear pending (the PATCH covered it).
        // Otherwise keep the local layout object BY REFERENCE (so RGL and `useLayoutSave`'s effect do
        // not re-run on it), update every other field, and leave `hasPendingLayout` for `useLayoutSave`
        // to recompute against the server baseline: the newer edit stays pending for the next flush.
        const { sentLayout } = action.meta.arg;
        state.layoutSaveSeq = (state.layoutSaveSeq ?? 0) + 1;
        state.items = state.items.map((dashboard) => {
          if (dashboard.id !== action.payload.id) return dashboard;
          if (areDashboardLayoutsEqual(dashboard.layout, sentLayout)) {
            state.hasPendingLayout = false;
            return withKnownFlag(dashboard, action.payload);
          }
          return keepLocalLayout(action.payload, dashboard);
        });
      })
      .addCase(repairDashboardLayout.fulfilled, (state, action) => {
        // Adopt the server's layout only over the layout the repair was computed from; a newer local
        // edit keeps its layout (by reference) and the server already holds the repair.
        const { expectedLayout } = action.meta.arg;
        state.items = state.items.map((dashboard) => {
          if (dashboard.id !== action.payload.id) return dashboard;
          if (areDashboardLayoutsEqual(dashboard.layout, expectedLayout)) {
            return withKnownFlag(dashboard, action.payload);
          }
          return keepLocalLayout(action.payload, dashboard);
        });
      })
      .addCase(createDashboard.fulfilled, (state, action) => {
        upsertDashboardById(state.items, action.payload);
        state.selectedDashboardId = realIdOrNull(action.payload.id);
      })
      .addCase(renameDashboard.fulfilled, (state, action) => {
        state.items = state.items.map((dashboard) =>
          dashboard.id === action.payload.id ? withKnownFlag(dashboard, action.payload) : dashboard,
        );
      })
      // F-031 defense-in-depth: DashboardList.tsx now surfaces these three
      // failures inline via `.unwrap()`, but recording the rejection on
      // `state.error` too means a caller that dispatches these thunks
      // without unwrapping (present or future) still can't silently drop a
      // failure on the floor.
      .addCase(renameDashboard.rejected, (state, action) => {
        state.error = action.payload ?? "Failed to rename dashboard.";
      })
      .addCase(deleteDashboard.fulfilled, (state, action) => {
        state.items = state.items.filter((d) => d.id !== action.payload);
        if (state.selectedDashboardId === action.payload) {
          state.selectedDashboardId = getMostRecentDashboardId(state.items);
        }
      })
      .addCase(deleteDashboard.rejected, (state, action) => {
        state.error = action.payload ?? "Failed to delete dashboard.";
      })
      .addCase(duplicateDashboard.fulfilled, (state, action) => {
        upsertDashboardById(state.items, action.payload.dashboard);
        state.selectedDashboardId = realIdOrNull(action.payload.dashboard.id);
      })
      .addCase(duplicateDashboard.rejected, (state, action) => {
        state.error = action.payload ?? "Failed to duplicate dashboard.";
      })
      .addCase(importDashboard.fulfilled, (state, action) => {
        upsertDashboardById(state.items, action.payload.dashboard);
        state.selectedDashboardId = realIdOrNull(action.payload.dashboard.id);
      })
      .addCase(applyProposal.fulfilled, (state, action) => {
        upsertDashboardById(state.items, action.payload.dashboard);
        state.selectedDashboardId = realIdOrNull(action.payload.dashboard.id);
      });
  },
});

export const {
  setSelectedDashboardId,
  setDashboardLayoutLocally,
  dashboardLayoutAdopted,
  setLayoutPending,
  dashboardUpserted,
  dashboardPipelineFedObserved,
  dashboardRemoved,
} = dashboardsSlice.actions;
export const dashboardsReducer = dashboardsSlice.reducer;
