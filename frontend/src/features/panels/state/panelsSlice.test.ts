import {
  accumulatePanelUpdate,
  clearPendingPanelUpdates,
  createPanel,
  fetchPanelPage,
  fetchPanels,
  panelsReducer,
  updatePanelAppearance,
  updatePanelsBatch,
} from "./panelsSlice";
import { importDashboard } from "../../dashboards/state/dashboardsSlice";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { defaultMeta, basePanel } from "../test/panelsSliceHelpers";

describe("panelsSlice", () => {
  it("stores backend panels for the selected dashboard", () => {
    const nextState = panelsReducer(
      undefined,
      fetchPanels.fulfilled([basePanel], "request-id", "dashboard-1"),
    );

    expect(nextState.items).toHaveLength(1);
    expect(nextState.items[0]).toMatchObject({
      dashboardId: "dashboard-1",
      title: "Latency",
    });
    expect(nextState.status).toBe("succeeded");
  });

  it("stores an error when panel loading fails", () => {
    const nextState = panelsReducer(
      undefined,
      fetchPanels.rejected(null, "request-id", "dashboard-1", "Failed to load panels."),
    );

    expect(nextState.status).toBe("failed");
    expect(nextState.error).toBe("Failed to load panels.");
  });

  it("replaces the updated panel appearance after a save", () => {
    const initialState = panelsReducer(
      undefined,
      fetchPanels.fulfilled([basePanel], "request-id", "dashboard-1"),
    );

    const nextState = panelsReducer(
      initialState,
      updatePanelAppearance.fulfilled(
        {
          ...basePanel,
          meta: { ...defaultMeta, lastUpdated: "2026-03-14T02:00:00Z" },
          appearance: { background: "#111827", color: "#f8fafc", transparency: 0.45 },
        },
        "request-id-2",
        {
          panelId: "panel-1",
          appearance: { background: "#111827", color: "#f8fafc", transparency: 0.45 },
        },
      ),
    );

    expect(nextState.items[0].appearance.transparency).toBe(0.45);
    expect(nextState.items[0].appearance.background).toBe("#111827");
  });

  it("stores a create error when panel creation fails", () => {
    const initialState = panelsReducer(
      undefined,
      fetchPanels.fulfilled([], "request-id", "dashboard-1"),
    );

    const nextState = panelsReducer(
      initialState,
      createPanel.rejected(null, "request-id-2", { dashboardId: "dashboard-1", type: "output" }),
    );

    expect(nextState.error).toBe("Failed to create panel.");
  });

  it("replaces panels and sets loadedDashboardId when importDashboard fulfills", () => {
    const initialState = panelsReducer(
      undefined,
      fetchPanels.fulfilled([basePanel], "request-id", "dashboard-1"),
    );

    const importedPanel = makeOutputPanel({
      id: "panel-imported",
      dashboardId: "dashboard-imported",
      title: "Latency",
      meta: defaultMeta,
      appearance: { background: "transparent", color: "inherit", transparency: 0 },
    });

    const nextState = panelsReducer(
      initialState,
      importDashboard.fulfilled(
        {
          dashboard: {
            id: "dashboard-imported",
            name: "Operations",
            meta: defaultMeta,
            appearance: { background: "transparent", gridBackground: "transparent" },
            layout: { lg: [], md: [], sm: [], xs: [] },
          },
          panels: [importedPanel],
        },
        "req-import",
        {
          version: 2,
          dashboard: {
            name: "Operations",
            appearance: {},
            layout: { lg: [], md: [], sm: [], xs: [] },
          },
          panels: [],
        },
      ),
    );

    expect(nextState.items).toHaveLength(1);
    expect(nextState.items[0].id).toBe("panel-imported");
    expect(nextState.loadedDashboardId).toBe("dashboard-imported");
    expect(nextState.status).toBe("succeeded");
  });

  // Task 5.1 — accumulatePanelUpdate merges fields and patches items; clearPendingPanelUpdates resets
  it("accumulatePanelUpdate merges fields into pendingPanelUpdates and patches items optimistically", () => {
    const withPanel = panelsReducer(
      undefined,
      fetchPanels.fulfilled([basePanel], "req", "dashboard-1"),
    );

    const nextState = panelsReducer(
      withPanel,
      accumulatePanelUpdate({ panelId: "panel-1", fields: { title: "Updated" } }),
    );

    expect(nextState.pendingPanelUpdates["panel-1"]).toEqual({ title: "Updated" });
    expect(nextState.items[0].title).toBe("Updated");
  });

  it("clearPendingPanelUpdates resets the pending map to empty", () => {
    const withPanel = panelsReducer(
      undefined,
      fetchPanels.fulfilled([basePanel], "req", "dashboard-1"),
    );
    const withPending = panelsReducer(
      withPanel,
      accumulatePanelUpdate({ panelId: "panel-1", fields: { title: "Staged" } }),
    );

    const cleared = panelsReducer(withPending, clearPendingPanelUpdates());

    expect(cleared.pendingPanelUpdates).toEqual({});
    // optimistic patch in items is preserved after clear
    expect(cleared.items[0].title).toBe("Staged");
  });

  // Task 5.2 — two accumulations for the same panel ID merge (later write wins per field)
  it("two accumulatePanelUpdate calls for the same panel merge with last-write-wins semantics", () => {
    const withPanel = panelsReducer(
      undefined,
      fetchPanels.fulfilled([basePanel], "req", "dashboard-1"),
    );

    const after1 = panelsReducer(
      withPanel,
      accumulatePanelUpdate({
        panelId: "panel-1",
        fields: { title: "First title", type: "output" },
      }),
    );
    const after2 = panelsReducer(
      after1,
      accumulatePanelUpdate({
        panelId: "panel-1",
        fields: { title: "Second title" },
      }),
    );

    expect(after2.pendingPanelUpdates["panel-1"]).toEqual({
      title: "Second title",
      type: "output",
    });
    expect(after2.items[0].title).toBe("Second title");
    expect(after2.items[0].type).toBe("output");
  });

  // Task 5.3 — failed updatePanelsBatch does NOT clear pendingPanelUpdates
  it("a rejected updatePanelsBatch does not clear pendingPanelUpdates", () => {
    const withPanel = panelsReducer(
      undefined,
      fetchPanels.fulfilled([basePanel], "req", "dashboard-1"),
    );
    const withPending = panelsReducer(
      withPanel,
      accumulatePanelUpdate({ panelId: "panel-1", fields: { title: "Unsaved" } }),
    );

    // Simulate a rejected batch (the slice has no handler for updatePanelsBatch.rejected)
    const afterReject = panelsReducer(
      withPending,
      updatePanelsBatch.rejected(null, "req-batch", {
        fields: ["title"],
        panels: [{ id: "panel-1", title: "Unsaved" }],
      }),
    );

    expect(afterReject.pendingPanelUpdates["panel-1"]).toEqual({ title: "Unsaved" });
  });

  describe("fetchPanelPage", () => {
    it("initial load (page 0) populates rows and hasMore", () => {
      const rows = [{ n: 1 }, { n: 2 }];
      const arg = {
        panelId: "panel-1",
        dashboardId: "dash-1",
        outputId: "output-1",
        page: 0,
        pageSize: 50,
      };
      // HEL-1027 skeptic-final-1.md CR2 — `.fulfilled` now checks `latestFetchRequestId`
      // (populated by `.pending`), which every REAL dispatch sets first; this test mirrors that
      // real order rather than constructing `.fulfilled` in isolation.
      const afterPending = panelsReducer(undefined, fetchPanelPage.pending("req", arg));
      const nextState = panelsReducer(
        afterPending,
        fetchPanelPage.fulfilled(
          {
            panelId: "panel-1",
            page: 0,
            rows,
            hasMore: true,
            materialized: true,
            total: 2,
            generation: 3,
          },
          "req",
          arg,
        ),
      );

      expect(nextState.paginationState["panel-1"]).toEqual({
        currentPage: 0,
        hasMore: true,
        isLoadingMore: false,
        rows,
        materialized: true,
        total: 2,
        // HEL-1191 design.md D9a-i — a legitimate shape change: the page-0 request's query is now
        // recorded on the entry (`crossFilterEq` is `null` when none was sent).
        lastQuery: { outputId: "output-1", crossFilterEq: null },
        // HEL-1392 design.md D2 -- a settled page-0 window records that it succeeded and under
        // which freshness generation, so a remounting card can tell whether it may reuse it.
        lastFetchOk: true,
        generation: 3,
        lastError: null,
      });
    });

    it("load-more (page > 0) appends rows to existing state", () => {
      const firstRows = [{ n: 1 }, { n: 2 }];
      const moreRows = [{ n: 3 }, { n: 4 }];
      const firstArg = {
        panelId: "panel-1",
        dashboardId: "dash-1",
        outputId: "output-1",
        page: 0,
        pageSize: 2,
      };
      const secondArg = {
        panelId: "panel-1",
        dashboardId: "dash-1",
        outputId: "output-1",
        page: 1,
        pageSize: 2,
      };

      const afterFirstPending = panelsReducer(undefined, fetchPanelPage.pending("req-1", firstArg));
      const afterFirstPage = panelsReducer(
        afterFirstPending,
        fetchPanelPage.fulfilled(
          {
            panelId: "panel-1",
            page: 0,
            rows: firstRows,
            hasMore: true,
            materialized: true,
            total: firstRows.length,
          },
          "req-1",
          firstArg,
        ),
      );

      const afterSecondPending = panelsReducer(
        afterFirstPage,
        fetchPanelPage.pending("req-2", secondArg),
      );
      const afterSecondPage = panelsReducer(
        afterSecondPending,
        fetchPanelPage.fulfilled(
          {
            panelId: "panel-1",
            page: 1,
            rows: moreRows,
            hasMore: false,
            materialized: true,
            total: firstRows.length + moreRows.length,
          },
          "req-2",
          secondArg,
        ),
      );

      expect(afterSecondPage.paginationState["panel-1"].rows).toHaveLength(4);
      expect(afterSecondPage.paginationState["panel-1"].rows).toEqual([...firstRows, ...moreRows]);
      expect(afterSecondPage.paginationState["panel-1"].hasMore).toBe(false);
      expect(afterSecondPage.paginationState["panel-1"].currentPage).toBe(1);
    });
  });
});
