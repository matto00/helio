import { createSlice, type PayloadAction } from "@reduxjs/toolkit";

import { addPanelLifecycleCases } from "./panelsLifecycleCases";
import { addPanelPageCases } from "./panelsPageCases";
import { withPendingOverlay, type PanelsState } from "./panelsSliceState";
import type {
  Panel,
  PanelBatchItem,
  PanelLastQuery,
  PanelPaginationState,
  PanelUpdateFields,
  SelectionDescriptor,
  UpdatePanelsBatchRequest,
} from "../types/panel";

const initialState: PanelsState = {
  items: [],
  loadedDashboardId: null,
  status: "idle",
  error: null,
  pendingPanelUpdates: {},
  lastSavedAt: null,
  paginationState: {},
  interactionState: {},
  crossFilter: null,
  staleDashboardId: null,
  panelCreationModalOpen: false,
  latestFetchRequestId: {},
  restoringDashboardId: null,
  itemsOrigin: "network",
  loadId: 0,
  panelSaveSeq: 0,
};

const panelsSlice = createSlice({
  name: "panels",
  initialState,
  reducers: {
    accumulatePanelUpdate(
      state,
      action: PayloadAction<{ panelId: string; fields: PanelUpdateFields }>,
    ) {
      const { panelId, fields } = action.payload;
      const pending = state.pendingPanelUpdates[panelId];
      // HEL-1615: `fields.appearance` is a PARTIAL patch (the server merges it, HEL-362), so mirror the merge here:
      // over the previously staged patch (two saves before a flush both reach the batch) and, for the local item,
      // over the stored appearance (a stored `chart` and untouched scalars survive until the flush).
      // The mirror is deliberately SHALLOW and covers only what the client sends: it does not replicate the server's
      // `null` handling (`null` resets a top-level key to its default, `chart: null` clears the chart) nor the
      // field-level merge inside `chart`; a `chart` key present in a patch replaces the staged/local chart whole.
      state.pendingPanelUpdates[panelId] = {
        ...pending,
        ...fields,
        ...(fields.appearance
          ? { appearance: { ...pending?.appearance, ...fields.appearance } }
          : {}),
      };
      // Title / appearance / type are common to every subtype; the spread
      // narrows correctly at runtime even though TS sees the union shape.
      // Applied with the INCREMENT (`fields`): earlier staged values are already in the item.
      state.items = state.items.map((panel) =>
        panel.id === panelId ? withPendingOverlay(panel, fields) : panel,
      );
    },
    clearPendingPanelUpdates(state) {
      state.pendingPanelUpdates = {};
    },
    /** HEL-1575 task 4.5(5): a successful batch save clears only the pending entries it SENT, and only
     *  while the entry still holds what was sent -- an edit staged on another panel (or re-edited on the
     *  same one) during the round trip survives. */
    clearSentPendingPanelUpdates(state, action: PayloadAction<Record<string, PanelUpdateFields>>) {
      for (const [panelId, sent] of Object.entries(action.payload)) {
        const current = state.pendingPanelUpdates[panelId];
        if (current && JSON.stringify(current) === JSON.stringify(sent)) {
          delete state.pendingPanelUpdates[panelId];
        }
      }
    },
    /** HEL-2171 D3: drops the staged edits of panels a complete fresh read showed are gone (the 404 recovery in `flushPanelBatch`). */
    dropPendingPanelUpdates(state, action: PayloadAction<string[]>) {
      for (const panelId of action.payload) delete state.pendingPanelUpdates[panelId];
    },
    resetPanelSaveState(state) {
      state.pendingPanelUpdates = {};
      state.lastSavedAt = null;
    },
    // Task 3.5 — resetPanelPagination clears per-panel pagination state
    resetPanelPagination(state, action: PayloadAction<string>) {
      delete state.paginationState[action.payload];
    },
    /** HEL-1780 D4(e) -- records a panel's new FULL query intent as its window's `lastQuery` WITHOUT a request: a client-only
     *  change (a sort/filter/cross-filter the per-panel route may not be sent) leaves the window's server part as it is, so
     *  the loaded rows stay and only the replay/Load-more intent moves. Never touches `latestFetchRequestId` or the rows. */
    panelQueryRecorded(state, action: PayloadAction<{ panelId: string; query: PanelLastQuery }>) {
      const entry = state.paginationState[action.payload.panelId];
      if (entry) entry.lastQuery = action.payload.query;
    },
    /** HEL-1575 D4 -- restores a valid warm panel list for a dashboard WITHOUT a request. Applies the same
     *  resets as `fetchPanels.pending` (interaction state, cross-filter) and lands `succeeded`. */
    panelsRestored(state, action: PayloadAction<{ dashboardId: string; items: Panel[] }>) {
      state.items = action.payload.items;
      state.loadedDashboardId = action.payload.dashboardId;
      state.status = "succeeded";
      state.error = null;
      state.staleDashboardId = null;
      state.interactionState = {};
      state.crossFilter = null;
      state.restoringDashboardId = null;
      state.itemsOrigin = "restored";
    },
    /** HEL-1575 D5 -- hydrates restored row windows. NEVER clobbers: a panel that already has a window
     *  (settled or in flight) is skipped, and `latestFetchRequestId` is never touched. */
    paginationHydrated(state, action: PayloadAction<Record<string, PanelPaginationState>>) {
      for (const [panelId, window] of Object.entries(action.payload)) {
        if (state.paginationState[panelId] === undefined) state.paginationState[panelId] = window;
      }
    },
    restoreStarted(state, action: PayloadAction<string>) {
      state.restoringDashboardId = action.payload;
    },
    restoreFinished(state) {
      state.restoringDashboardId = null;
    },
    // HEL-548 D5a — mirrors setAddSourceModalOpen/setCreatePipelineModalOpen/
    // setCreateMetricModalOpen. Set from PanelList's two triggers (header
    // "Add panel" and the "No panels yet" empty-state CTA, via
    // useCreatePanelAction) and reset from PanelList's unmount cleanup.
    setPanelCreationModalOpen(state, action: PayloadAction<boolean>) {
      state.panelCreationModalOpen = action.payload;
    },
    // HEL-572 design.md D1 — records a chart click's (or an ActionsMenu
    // "Inspect" open's) resolved selection for the panel it belongs to.
    selectDataPoint(state, action: PayloadAction<SelectionDescriptor>) {
      state.interactionState[action.payload.panelId] = action.payload;
    },
    // HEL-572 design.md D5 — the inspect view's clear/return control. A
    // panel's selection is cleared ONLY here, on panel delete, or on
    // dashboard switch — never as a side effect of any inspect view
    // (this panel's or another's) merely opening or closing.
    clearSelection(state, action: PayloadAction<string>) {
      delete state.interactionState[action.payload];
    },
    // HEL-588 design.md D2/D3 — the ONLY writer is `PanelInspectView`'s
    // footer action (never a chart click). Re-setting an IDENTICAL
    // descriptor (same panelId/dimension/value/series) is a genuine no-op —
    // the draft is left untouched so `state.crossFilter`'s reference is
    // unchanged too (spec.md "idempotent, not a toggle"; tasks.md 6.3).
    setCrossFilter(state, action: PayloadAction<SelectionDescriptor>) {
      const next = action.payload;
      const current = state.crossFilter;
      if (
        current &&
        current.panelId === next.panelId &&
        current.dimension === next.dimension &&
        current.value === next.value &&
        current.series === next.series
      ) {
        return;
      }
      state.crossFilter = next;
    },
    // HEL-588 spec.md "the indicator's clear control is the only way to
    // clear an active cross-filter (aside from panel deletion or dashboard
    // switch)" — the CrossFilterIndicator's clear-all control.
    clearCrossFilter(state) {
      state.crossFilter = null;
    },
  },
  extraReducers: (builder) => {
    addPanelLifecycleCases(builder);
    addPanelPageCases(builder);
  },
});

export const {
  accumulatePanelUpdate,
  clearPendingPanelUpdates,
  clearSentPendingPanelUpdates,
  dropPendingPanelUpdates,
  resetPanelSaveState,
  resetPanelPagination,
  panelQueryRecorded,
  panelsRestored,
  paginationHydrated,
  restoreStarted,
  restoreFinished,
  setPanelCreationModalOpen,
  selectDataPoint,
  clearSelection,
  setCrossFilter,
  clearCrossFilter,
} = panelsSlice.actions;
export const panelsReducer = panelsSlice.reducer;

// Re-export the thunks and the cache-invalidation action so existing
// consumers can keep importing from `panelsSlice` (the public surface stays
// stable; the implementation now lives across `panelThunks.ts` and
// `panelActions.ts`).
export {
  createPanel,
  deletePanel,
  duplicatePanel,
  fetchPanelPage,
  fetchPanels,
  updatePanelAppearance,
  updatePanelDivider,
  updatePanelForm,
  updatePanelImage,
  updatePanelMarkdownContent,
  updatePanelOutputControls,
  updatePanelsBatch,
  updatePanelTextContent,
  updatePanelTitle,
} from "./panelThunks";
export { markDashboardPanelsStale } from "./panelActions";

/** HEL-516 design.md D3b/task 1.2a — extracted from `PanelList.tsx`'s
 *  `showPanelGridSkeleton` clause (`items.length === 0 || items[0].dashboardId !==
 *  selectedDashboardId`), which was an inline condition, not a reusable predicate. A dashboard
 *  switch leaves the previous dashboard's panels in `items` while the new dashboard's
 *  `fetchPanels` is in flight (`fetchPanels.pending` does not clear `items`) — this is the single
 *  source of truth for "do `items` genuinely belong to `dashboardId` right now", consumed by both
 *  `PanelList` (inverted, to decide when to show the skeleton) and the app-shell `OutputPicker`
 *  mount (to decide whether it's safe to pass `items` as `currentDashboardPanels` off-route). */
export function panelsMatchDashboard(items: Panel[], dashboardId: string): boolean {
  return items.length > 0 && items[0].dashboardId === dashboardId;
}

export function buildBatchRequest(
  pending: Record<string, PanelUpdateFields>,
): UpdatePanelsBatchRequest {
  const allFields = new Set<string>();
  const panels: PanelBatchItem[] = [];

  for (const [id, fields] of Object.entries(pending)) {
    Object.keys(fields).forEach((key) => allFields.add(key));
    // The accumulator only collects title / appearance / type; config-affecting
    // edits flow through their own typed thunks.
    const item: PanelBatchItem = { id };
    if (fields.title !== undefined) item.title = fields.title;
    if (fields.appearance !== undefined) item.appearance = fields.appearance;
    if (fields.type !== undefined) item.type = fields.type;
    panels.push(item);
  }

  return {
    fields: Array.from(allFields),
    panels,
  };
}
