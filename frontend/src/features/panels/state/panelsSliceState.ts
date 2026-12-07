import type {
  Panel,
  PanelPaginationState,
  PanelUpdateFields,
  SelectionDescriptor,
} from "../types/panel";

/** The `panels` slice's state shape (split out of `panelsSlice.ts` with the helpers that read it). */
export interface PanelsState {
  items: Panel[];
  loadedDashboardId: string | null;
  status: "idle" | "loading" | "succeeded" | "failed";
  error: string | null;
  pendingPanelUpdates: Record<string, PanelUpdateFields>;
  /** HEL-1657 -- the shared last-saved time of EITHER save path: a panel batch save or a layout-only save. */
  lastSavedAt: number | null;
  /** Pagination state for table panels, keyed by panelId */
  paginationState: Record<string, PanelPaginationState>;
  /** HEL-572 design.md D1 — the chart-drilldown-inspect click→selection
   *  descriptor, keyed by panelId. View state only (never persisted/sent to
   *  the backend), cleared on panel delete and dashboard switch (see the
   *  `deletePanel.fulfilled` and `fetchPanels.pending` cases below) — never
   *  as a side effect of a DIFFERENT panel's inspect view opening/closing. */
  interactionState: Record<string, SelectionDescriptor | null>;
  /** HEL-588 design.md D2 — the single dashboard-wide active cross-filter,
   *  set ONLY via `PanelInspectView`'s "Filter dashboard by..." footer
   *  action (never by a chart click — `interactionState` above stays the
   *  click→selection descriptor; this is a SEPARATE piece of state so a
   *  chart click can never implicitly change it). View state only — never
   *  persisted, never sent to the backend. Cleared on dashboard switch
   *  (`fetchPanels.pending`, mirroring `interactionState`'s own reset point)
   *  and when the originating panel is deleted (`deletePanel.fulfilled`). */
  crossFilter: SelectionDescriptor | null;
  /** HEL-548 D1 — the dashboard id `markDashboardPanelsStale` most recently
   *  invalidated, or `null` once a `fetchPanels` for it has been dispatched.
   *  Purely additive: it does NOT widen the `status` union (D1 rejects that
   *  explicitly). Its only job is telling apart panel-list `PanelList`'s two
   *  `idle` states that otherwise look identical (`loadedDashboardId: null`,
   *  `items: []`, `status: "idle"`) — the pre-dispatch frame (fetch coming,
   *  render the skeleton) from the post-delete terminal state (no fetch
   *  coming, render the empty state) — see D2. */
  staleDashboardId: string | null;
  /** HEL-548 D5a — `PanelCreationModal`'s open flag, lifted out of
   *  `PanelList`'s local `useState` into Redux (mirroring
   *  `setAddSourceModalOpen`/`setCreatePipelineModalOpen`/
   *  `setCreateMetricModalOpen`) so `useCreatePanelAction()` can be a hook.
   *  Reset on `PanelList` unmount (see `PanelList.tsx`'s cleanup effect) —
   *  unlike its three siblings, a slice flag outlives the component that set
   *  it, so leaving this unreset would let a `Cmd/Ctrl+K` navigate-away
   *  re-open the modal unbidden on the next visit to `/`. */
  panelCreationModalOpen: boolean;
  /** HEL-1027 skeptic-final-1.md CR2 — the most recently DISPATCHED `fetchPanelPage` requestId
   *  per panel (`createAsyncThunk`'s own `action.meta.requestId`, recorded in `.pending`), so
   *  `.fulfilled`/`.rejected` can detect and discard a STALE response that settles after a NEWER
   *  request for the same panel has already been dispatched — e.g. React StrictMode's mount-effect
   *  double-invoke racing a sort/filter-driven refetch, or two rapid sort/filter changes. Ordered
   *  by DISPATCH time, not settlement time, which is what makes this correct regardless of which
   *  promise resolves first. */
  latestFetchRequestId: Record<string, string>;
  /** HEL-1575 task 4.5(6) -- the dashboard whose warm copy is being read from the browser store (a lazy
   *  restore waits at most 500 ms). `PanelList` shows the grid skeleton for it instead of a blank frame. */
  restoringDashboardId?: string | null;
  /** HEL-1584 D4 -- where `items` last came from: `network` for a server response (`fetchPanels`, a duplicated or
   *  imported dashboard), `restored` for the warm copy (`panelsRestored`). The grid's cold-load entrance plays only for
   *  `network`; a warm restore is instant. */
  itemsOrigin?: "network" | "restored";
  /** HEL-1584 D4 -- incremented by every network replacement of `items`; never reset or reused, so `dashboardId:loadId`
   *  names one load of one dashboard's panels. `panelsRestored` leaves it alone. Both fields are optional so a state
   *  literal built before them (a test fixture) still type-checks; readers default to `network` and 0. */
  loadId?: number;
  /** HEL-1584 D11a -- incremented by every successful `updatePanelsBatch`; see `dashboardsSlice.layoutSaveSeq`. */
  panelSaveSeq?: number;
}

/** HEL-1828: the staged edit shown over a panel: `fields` shallow-merged onto it, with `appearance` merged key by key
 *  (the shallow mirror of the server's partial-appearance merge, HEL-1615). Shared by staging and by every reducer that
 *  replaces a panel with a server copy, so the two cannot drift. */
export function withPendingOverlay(panel: Panel, fields: PanelUpdateFields | undefined): Panel {
  if (!fields) return panel;
  return {
    ...panel,
    ...fields,
    ...(fields.appearance ? { appearance: { ...panel.appearance, ...fields.appearance } } : {}),
  } as Panel;
}

/** HEL-1828: replaces the local copy of `serverPanel` and re-applies that panel's still-pending staged update on top, so
 *  a save response that does not yet carry a staged title/appearance never reverts it on screen. Never writes
 *  `pendingPanelUpdates`: the batch flush still sends each staged field exactly once. */
export function replacePanelFromServer(state: PanelsState, serverPanel: Panel): void {
  state.items = state.items.map((panel) =>
    panel.id === serverPanel.id
      ? withPendingOverlay(
          carryOutputAccess(panel, serverPanel),
          state.pendingPanelUpdates[serverPanel.id],
        )
      : panel,
  );
}

/** HEL-1863: `outputAccess` is read at list time only, so a write response (title, appearance, controls, layout, the
 *  batch save) never carries it. A stored panel's marker is carried onto the response while the bound Output is unchanged;
 *  a write that changes the Output (a rebind) drops it, and the next list read is authoritative. */
function carryOutputAccess(stored: Panel, serverPanel: Panel): Panel {
  if (stored.outputAccess !== "removed" || serverPanel.outputAccess !== undefined)
    return serverPanel;
  if (stored.type !== "output" || serverPanel.type !== "output") return serverPanel;
  return stored.config.outputId === serverPanel.config.outputId
    ? { ...serverPanel, outputAccess: "removed" }
    : serverPanel;
}
