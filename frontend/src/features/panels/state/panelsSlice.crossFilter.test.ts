import { configureStore } from "@reduxjs/toolkit";
import * as panelService from "../services/panelService";
import {
  clearCrossFilter,
  createPanel,
  deletePanel,
  fetchPanels,
  markDashboardPanelsStale,
  panelsReducer,
  setCrossFilter,
  updatePanelMarkdownContent,
  updatePanelsBatch,
} from "./panelsSlice";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { makeMarkdownPanel, makeOutputPanel } from "../../../test/panelFixtures";
import { defaultMeta, basePanel } from "../test/panelsSliceHelpers";

describe("panelsSlice", () => {
  // HEL-588 tasks.md 6.3 — setCrossFilter / clearCrossFilter, and the three
  // reset points (dashboard switch, origin-panel delete, clear-all).
  describe("crossFilter (HEL-588)", () => {
    const descriptorA = {
      panelId: "panel-1",
      dimension: "quarter",
      value: "Q1",
      series: "revenue",
    };
    const descriptorB = {
      panelId: "panel-2",
      dimension: "region",
      value: "East",
      series: "cost",
    };

    it("starts as null in initial state", () => {
      const state = panelsReducer(undefined, { type: "@@INIT" });
      expect(state.crossFilter).toBeNull();
    });

    it("setCrossFilter sets the active cross-filter", () => {
      const state = panelsReducer(undefined, setCrossFilter(descriptorA));
      expect(state.crossFilter).toEqual(descriptorA);
    });

    it("setCrossFilter with a DIFFERENT selection replaces the active cross-filter", () => {
      const withA = panelsReducer(undefined, setCrossFilter(descriptorA));
      const withB = panelsReducer(withA, setCrossFilter(descriptorB));
      expect(withB.crossFilter).toEqual(descriptorB);
    });

    // spec.md "re-activating the filter action for the identical selection is
    // a no-op" — proven via reference equality, not just value equality: the
    // reducer must leave `state.crossFilter` completely untouched, not merely
    // replace it with an equal-by-value object.
    it("re-setting an IDENTICAL descriptor is a no-op (same reference, not just equal value)", () => {
      const withA = panelsReducer(undefined, setCrossFilter(descriptorA));
      const again = panelsReducer(withA, setCrossFilter({ ...descriptorA }));
      expect(again.crossFilter).toBe(withA.crossFilter);
    });

    it("clearCrossFilter clears the active cross-filter", () => {
      const withA = panelsReducer(undefined, setCrossFilter(descriptorA));
      const cleared = panelsReducer(withA, clearCrossFilter());
      expect(cleared.crossFilter).toBeNull();
    });

    it("fetchPanels.pending (dashboard switch) clears the active cross-filter", () => {
      const withA = panelsReducer(undefined, setCrossFilter(descriptorA));
      const afterSwitch = panelsReducer(withA, fetchPanels.pending("req", "dashboard-2"));
      expect(afterSwitch.crossFilter).toBeNull();
    });

    it("deletePanel.fulfilled clears the cross-filter when the deleted panel originated it", () => {
      const withA = panelsReducer(undefined, setCrossFilter(descriptorA));
      const afterDelete = panelsReducer(
        withA,
        deletePanel.fulfilled("panel-1", "req", { panelId: "panel-1", dashboardId: "dashboard-1" }),
      );
      expect(afterDelete.crossFilter).toBeNull();
    });

    it("deletePanel.fulfilled leaves the cross-filter untouched when a DIFFERENT panel is deleted", () => {
      const withA = panelsReducer(undefined, setCrossFilter(descriptorA));
      const afterDelete = panelsReducer(
        withA,
        deletePanel.fulfilled("panel-2", "req", { panelId: "panel-2", dashboardId: "dashboard-1" }),
      );
      expect(afterDelete.crossFilter).toEqual(descriptorA);
    });
  });

  // Task 4.1 — createPanel thunk passes outputId through to the service request
  describe("createPanel thunk", () => {
    afterEach(() => {
      jest.restoreAllMocks();
    });

    it("includes outputId in the service request when provided", async () => {
      const mockCreatedPanel = makeOutputPanel({ id: "panel-1", dashboardId: "dashboard-1" });
      jest.spyOn(panelService, "createPanel").mockResolvedValue(mockCreatedPanel);
      // Also mock fetchPanels so the thunk doesn't error after create
      jest.spyOn(panelService, "fetchPanels").mockResolvedValue([mockCreatedPanel]);

      const store = configureStore({
        reducer: { panels: panelsReducer },
        preloadedState: {
          panels: {
            items: [],
            loadedDashboardId: "dashboard-1",
            status: "succeeded" as const,
            error: null,
            pendingPanelUpdates: {},
            lastSavedAt: null,
            paginationState: {},
            interactionState: {},
            crossFilter: null,
            // HEL-548 D1/D5a — PanelsState grew these two fields; this
            // literal is checked against the real (uncast) reducer type.
            staleDashboardId: null,
            panelCreationModalOpen: false,
            latestFetchRequestId: {},
          },
        },
      });

      const action = createPanel({
        dashboardId: "dashboard-1",
        type: "output",
        title: "Revenue",
        outputId: "out-x",
      });
      // @ts-expect-error — test store has fewer slices than the full RootState
      await store.dispatch(action);

      expect(panelService.createPanel).toHaveBeenCalledWith(
        "dashboard-1",
        "output",
        "Revenue",
        "out-x",
        undefined,
      );
    });

    // HEL-909 CR1 cycle-2 fix (evaluation-2.md finding 1): the client-side
    // mirror of the backend's `placeDefaultLayout` bug -- `createPanel` used
    // to overwrite md/sm/xs with a bare copy of the lg array (verbatim
    // `w`/`x`, not scaled to each breakpoint's own column count), destroying
    // any pre-existing, independently-customized per-breakpoint layout.
    it("adopts the server's per-breakpoint placement, appended to each breakpoint's own layout (HEL-1071)", async () => {
      // Distinct per-breakpoint y: the server places below EACH breakpoint's own bottom.
      const mockCreatedPanel = {
        ...makeOutputPanel({ id: "panel-new", dashboardId: "dashboard-1" }),
        layout: { x: 0, y: 5, w: 6, h: 4 },
        layouts: {
          lg: { x: 0, y: 5, w: 6, h: 4 },
          md: { x: 0, y: 10, w: 5, h: 4 },
          sm: { x: 0, y: 5, w: 3, h: 4 },
          xs: { x: 0, y: 7, w: 1, h: 4 },
        },
      };
      jest.spyOn(panelService, "createPanel").mockResolvedValue(mockCreatedPanel);
      jest.spyOn(panelService, "fetchPanels").mockResolvedValue([mockCreatedPanel]);

      const existingPanelId = "panel-existing";
      const store = configureStore({
        reducer: { panels: panelsReducer, dashboards: dashboardsReducer },
        preloadedState: {
          panels: {
            items: [],
            loadedDashboardId: "dashboard-1",
            status: "succeeded" as const,
            error: null,
            pendingPanelUpdates: {},
            lastSavedAt: null,
            paginationState: {},
            interactionState: {},
            crossFilter: null,
            staleDashboardId: null,
            panelCreationModalOpen: false,
            latestFetchRequestId: {},
          },
          dashboards: {
            items: [
              {
                id: "dashboard-1",
                name: "Ops",
                meta: defaultMeta,
                appearance: { background: "transparent", gridBackground: "transparent" },
                layout: {
                  lg: [{ panelId: existingPanelId, x: 8, y: 0, w: 4, h: 5 }],
                  md: [{ panelId: existingPanelId, x: 3, y: 1, w: 7, h: 9 }],
                  sm: [{ panelId: existingPanelId, x: 1, y: 2, w: 5, h: 3 }],
                  xs: [{ panelId: existingPanelId, x: 0, y: 0, w: 2, h: 7 }],
                },
              },
            ],
            selectedDashboardId: "dashboard-1",
            status: "succeeded" as const,
            error: null,
            hasPendingLayout: false,
          },
        },
      });

      const action = createPanel({
        dashboardId: "dashboard-1",
        type: "output",
        outputId: "out-x",
      });
      // @ts-expect-error — test store has fewer slices than the full RootState
      await store.dispatch(action);

      const dashboard = store.getState().dashboards.items[0];

      // Pre-existing md/sm/xs items survive unchanged (not overwritten by lg's array).
      expect(dashboard.layout.md[0]).toEqual({ panelId: existingPanelId, x: 3, y: 1, w: 7, h: 9 });
      expect(dashboard.layout.sm[0]).toEqual({ panelId: existingPanelId, x: 1, y: 2, w: 5, h: 3 });
      expect(dashboard.layout.xs[0]).toEqual({ panelId: existingPanelId, x: 0, y: 0, w: 2, h: 7 });

      // The new item is appended (not replacing), one per breakpoint.
      expect(dashboard.layout.lg).toHaveLength(2);
      expect(dashboard.layout.md).toHaveLength(2);
      expect(dashboard.layout.sm).toHaveLength(2);
      expect(dashboard.layout.xs).toHaveLength(2);

      // Each appended item IS the server's stored item for that breakpoint — no client projection.
      expect(dashboard.layout.lg[1]).toEqual({ panelId: "panel-new", x: 0, y: 5, w: 6, h: 4 });
      expect(dashboard.layout.md[1]).toEqual({ panelId: "panel-new", x: 0, y: 10, w: 5, h: 4 });
      expect(dashboard.layout.sm[1]).toEqual({ panelId: "panel-new", x: 0, y: 5, w: 3, h: 4 });
      expect(dashboard.layout.xs[1]).toEqual({ panelId: "panel-new", x: 0, y: 7, w: 1, h: 4 });
    });
  });

  it("replaces the updated panel when updatePanelMarkdownContent fulfills", () => {
    const markdownPanel = makeMarkdownPanel({
      id: "panel-1",
      dashboardId: "dashboard-1",
      title: "Latency",
      meta: defaultMeta,
      appearance: { background: "transparent", color: "inherit", transparency: 0 },
    });
    const initialState = panelsReducer(
      undefined,
      fetchPanels.fulfilled([markdownPanel], "request-id", "dashboard-1"),
    );

    const nextState = panelsReducer(
      initialState,
      updatePanelMarkdownContent.fulfilled(
        {
          ...markdownPanel,
          config: { content: "## Updated content" },
        },
        "request-id-4",
        { panelId: "panel-1", content: "## Updated content" },
      ),
    );

    const updated = nextState.items[0];
    expect(updated.type).toBe("markdown");
    if (updated.type === "markdown") {
      expect(updated.config.content).toBe("## Updated content");
    }
  });

  it("lastSavedAt starts as null in initial state", () => {
    const state = panelsReducer(undefined, { type: "@@INIT" });
    expect(state.lastSavedAt).toBeNull();
  });

  it("lastSavedAt is set to a timestamp when updatePanelsBatch fulfills", () => {
    const before = Date.now();
    const nextState = panelsReducer(
      undefined,
      updatePanelsBatch.fulfilled({ panels: [basePanel] }, "req-batch", {
        fields: ["title"],
        panels: [{ id: "panel-1", title: "Saved" }],
      }),
    );
    const after = Date.now();

    expect(nextState.lastSavedAt).not.toBeNull();
    expect(nextState.lastSavedAt).toBeGreaterThanOrEqual(before);
    expect(nextState.lastSavedAt).toBeLessThanOrEqual(after);
  });

  // Task 1.5 — HEL-548 D1's staleDashboardId discriminator.
  describe("staleDashboardId (HEL-548 D1)", () => {
    function loadedState() {
      const pending = panelsReducer(undefined, fetchPanels.pending("req-1", "dashboard-1"));
      return panelsReducer(pending, fetchPanels.fulfilled([basePanel], "req-1", "dashboard-1"));
    }

    it("markDashboardPanelsStale for the loaded dashboard records it, returns to idle, and clears loadedDashboardId", () => {
      const stale = panelsReducer(loadedState(), markDashboardPanelsStale("dashboard-1"));
      expect(stale.staleDashboardId).toBe("dashboard-1");
      expect(stale.status).toBe("idle");
      expect(stale.loadedDashboardId).toBeNull();
    });

    it("a subsequent fetchPanels.pending clears staleDashboardId", () => {
      const stale = panelsReducer(loadedState(), markDashboardPanelsStale("dashboard-1"));
      const refetching = panelsReducer(stale, fetchPanels.pending("req-2", "dashboard-1"));
      expect(refetching.staleDashboardId).toBeNull();
    });

    it("markDashboardPanelsStale for a DIFFERENT dashboard id leaves staleDashboardId/status/loadedDashboardId untouched", () => {
      const loaded = loadedState();
      const untouched = panelsReducer(loaded, markDashboardPanelsStale("dashboard-2"));
      expect(untouched.staleDashboardId).toBeNull();
      expect(untouched.status).toBe("succeeded");
      expect(untouched.loadedDashboardId).toBe("dashboard-1");
    });
  });

  // Task 1.6 — locks design.md D2's unstated premise: closing the panel
  // area's pre-dispatch frame (D2) depends on `fetchPanels`'s `condition`
  // (panelThunks.ts) never skipping a dispatch from the invalidated state
  // (status: "idle", loadedDashboardId: null). If a future edit to
  // `condition` silently starts skipping that dispatch, this test fails
  // loudly instead of quietly parking a permanent skeleton — the exact
  // failure HEL-528 wrote D11 to prevent.
  describe("fetchPanels condition (HEL-548 D2's unstated premise, locked)", () => {
    afterEach(() => {
      jest.restoreAllMocks();
    });

    it("a fetchPanels dispatch from the invalidated state (idle, loadedDashboardId null) is not skipped", async () => {
      jest.spyOn(panelService, "fetchPanels").mockResolvedValue([]);
      const store = configureStore({
        reducer: { panels: panelsReducer },
        preloadedState: {
          panels: {
            items: [],
            loadedDashboardId: null,
            status: "idle" as const,
            error: null,
            pendingPanelUpdates: {},
            lastSavedAt: null,
            paginationState: {},
            interactionState: {},
            crossFilter: null,
            staleDashboardId: "dashboard-1",
            panelCreationModalOpen: false,
            latestFetchRequestId: {},
          },
        },
      });

      // @ts-expect-error — test store has fewer slices than the full RootState
      const dispatched = store.dispatch(fetchPanels("dashboard-1"));
      // RTK's `condition` check (and the resulting `pending` dispatch, when
      // not skipped) runs synchronously before the payload creator's first
      // `await` — so if the dispatch were skipped, status would still read
      // "idle" here. Reading it BEFORE awaiting the thunk is what makes this
      // probe actually distinguish "skipped" from "dispatched".
      expect(store.getState().panels.status).toBe("loading");
      await dispatched;
    });
  });
});
