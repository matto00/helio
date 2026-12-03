import {
  clearSelection,
  deletePanel,
  fetchPanelPage,
  fetchPanels,
  panelsReducer,
  resetPanelPagination,
  selectDataPoint,
} from "./panelsSlice";

describe("panelsSlice", () => {
  describe("fetchPanelPage", () => {
    // HEL-1027 skeptic-final-1.md CR2 — the actual regression guard for the sequencing fix: a
    // response whose dispatch is no longer the latest recorded one for the panel must be
    // discarded even though it "fulfills" successfully, because a NEWER request has already
    // superseded it (e.g. a stale unfiltered response resolving after a newer filtered one).
    it("a stale fulfilled response (superseded by a later pending) is discarded, never overwriting the newer request's result", () => {
      const arg = {
        panelId: "panel-1",
        dashboardId: "dash-1",
        outputId: "output-1",
        page: 0,
        pageSize: 50,
      };
      const afterFirstPending = panelsReducer(undefined, fetchPanelPage.pending("req-old", arg));
      // A second, later request for the SAME panel supersedes the first before it resolves.
      const afterSecondPending = panelsReducer(
        afterFirstPending,
        fetchPanelPage.pending("req-new", arg),
      );
      const afterNewFulfills = panelsReducer(
        afterSecondPending,
        fetchPanelPage.fulfilled(
          {
            panelId: "panel-1",
            page: 0,
            rows: [{ n: "new" }],
            hasMore: false,
            materialized: true,
            total: 1,
          },
          "req-new",
          arg,
        ),
      );
      // The STALE (old) request finally resolves after the new one already landed.
      const afterStaleFulfills = panelsReducer(
        afterNewFulfills,
        fetchPanelPage.fulfilled(
          {
            panelId: "panel-1",
            page: 0,
            rows: [{ n: "stale" }],
            hasMore: true,
            materialized: true,
            total: 99,
          },
          "req-old",
          arg,
        ),
      );

      expect(afterStaleFulfills.paginationState["panel-1"].rows).toEqual([{ n: "new" }]);
      expect(afterStaleFulfills.paginationState["panel-1"].total).toBe(1);
    });

    it("a stale rejected response (superseded by a later pending) does not clear the newer request's isLoadingMore", () => {
      const arg = {
        panelId: "panel-1",
        dashboardId: "dash-1",
        outputId: "output-1",
        page: 0,
        pageSize: 50,
      };
      const afterFirstPending = panelsReducer(undefined, fetchPanelPage.pending("req-old", arg));
      const afterSecondPending = panelsReducer(
        afterFirstPending,
        fetchPanelPage.pending("req-new", arg),
      );
      const afterStaleRejects = panelsReducer(
        afterSecondPending,
        fetchPanelPage.rejected(new Error("stale failure"), "req-old", arg, {
          message: "stale failure",
          kind: "error",
        }),
      );

      expect(afterStaleRejects.paginationState["panel-1"].isLoadingMore).toBe(true);
    });

    it("pending sets isLoadingMore: true", () => {
      const nextState = panelsReducer(
        undefined,
        fetchPanelPage.pending("req", {
          panelId: "panel-1",
          dashboardId: "dash-1",
          outputId: "output-1",
          page: 0,
          pageSize: 50,
        }),
      );
      expect(nextState.paginationState["panel-1"].isLoadingMore).toBe(true);
    });
  });

  describe("resetPanelPagination", () => {
    it("clears pagination state for the given panelId", () => {
      const arg = {
        panelId: "panel-1",
        dashboardId: "dash-1",
        outputId: "output-1",
        page: 0,
        pageSize: 50,
      };
      const afterPending = panelsReducer(undefined, fetchPanelPage.pending("req", arg));
      const withPagination = panelsReducer(
        afterPending,
        fetchPanelPage.fulfilled(
          {
            panelId: "panel-1",
            page: 0,
            rows: [{ n: 1 }],
            hasMore: false,
            materialized: true,
            total: 1,
          },
          "req",
          arg,
        ),
      );

      expect(withPagination.paginationState["panel-1"]).toBeDefined();

      const cleared = panelsReducer(withPagination, resetPanelPagination("panel-1"));

      expect(cleared.paginationState["panel-1"]).toBeUndefined();
    });

    it("does not affect pagination state for other panels", () => {
      const arg1 = {
        panelId: "panel-1",
        dashboardId: "dash-1",
        outputId: "output-1",
        page: 0,
        pageSize: 50,
      };
      const arg2 = {
        panelId: "panel-2",
        dashboardId: "dash-1",
        outputId: "output-2",
        page: 0,
        pageSize: 50,
      };
      let state = panelsReducer(undefined, fetchPanelPage.pending("req-1", arg1));
      state = panelsReducer(
        state,
        fetchPanelPage.fulfilled(
          {
            panelId: "panel-1",
            page: 0,
            rows: [{ n: 1 }],
            hasMore: false,
            materialized: true,
            total: 1,
          },
          "req-1",
          arg1,
        ),
      );
      state = panelsReducer(state, fetchPanelPage.pending("req-2", arg2));
      state = panelsReducer(
        state,
        fetchPanelPage.fulfilled(
          {
            panelId: "panel-2",
            page: 0,
            rows: [{ n: 2 }],
            hasMore: false,
            materialized: true,
            total: 1,
          },
          "req-2",
          arg2,
        ),
      );

      const afterReset = panelsReducer(state, resetPanelPagination("panel-1"));

      expect(afterReset.paginationState["panel-1"]).toBeUndefined();
      expect(afterReset.paginationState["panel-2"]).toBeDefined();
    });
  });

  // HEL-572 tasks.md 1.2 — selectDataPoint / clearSelection reducers.
  describe("selectDataPoint / clearSelection", () => {
    it("selectDataPoint stores the descriptor keyed by panelId", () => {
      const state = panelsReducer(
        undefined,
        selectDataPoint({
          panelId: "panel-1",
          dimension: "quarter",
          value: "Q1",
          series: "revenue",
        }),
      );
      expect(state.interactionState["panel-1"]).toEqual({
        panelId: "panel-1",
        dimension: "quarter",
        value: "Q1",
        series: "revenue",
      });
    });

    it("selectDataPoint does not affect another panel's selection", () => {
      let state = panelsReducer(
        undefined,
        selectDataPoint({
          panelId: "panel-1",
          dimension: "quarter",
          value: "Q1",
          series: "revenue",
        }),
      );
      state = panelsReducer(
        state,
        selectDataPoint({ panelId: "panel-2", dimension: "region", value: "East", series: "cost" }),
      );
      expect(state.interactionState["panel-1"]).toMatchObject({ value: "Q1" });
      expect(state.interactionState["panel-2"]).toMatchObject({ value: "East" });
    });

    it("clearSelection removes only the given panel's selection", () => {
      let state = panelsReducer(
        undefined,
        selectDataPoint({
          panelId: "panel-1",
          dimension: "quarter",
          value: "Q1",
          series: "revenue",
        }),
      );
      state = panelsReducer(
        state,
        selectDataPoint({ panelId: "panel-2", dimension: "region", value: "East", series: "cost" }),
      );

      const cleared = panelsReducer(state, clearSelection("panel-1"));

      expect(cleared.interactionState["panel-1"]).toBeUndefined();
      expect(cleared.interactionState["panel-2"]).toMatchObject({ value: "East" });
    });
  });

  // HEL-572 tasks.md 1.3 — clearing on panel delete and dashboard switch.
  // Red-first per Standing Constraint C3: with the `delete
  // state.interactionState[action.payload]` line in `deletePanel.fulfilled`
  // (and the `state.interactionState = {}` line in `fetchPanels.pending`)
  // temporarily removed, both assertions below failed (the selection
  // survived) before being restored — see files-modified.md for the exact
  // probe output.
  describe("interactionState is cleared on panel delete and dashboard switch", () => {
    it("deletePanel.fulfilled clears the deleted panel's selection", () => {
      const withSelection = panelsReducer(
        undefined,
        selectDataPoint({
          panelId: "panel-1",
          dimension: "quarter",
          value: "Q1",
          series: "revenue",
        }),
      );
      expect(withSelection.interactionState["panel-1"]).toBeDefined();

      const afterDelete = panelsReducer(
        withSelection,
        deletePanel.fulfilled("panel-1", "req-1", {
          panelId: "panel-1",
          dashboardId: "dashboard-1",
        }),
      );

      expect(afterDelete.interactionState["panel-1"]).toBeUndefined();
    });

    it("deletePanel.fulfilled does not affect another panel's selection", () => {
      let state = panelsReducer(
        undefined,
        selectDataPoint({
          panelId: "panel-1",
          dimension: "quarter",
          value: "Q1",
          series: "revenue",
        }),
      );
      state = panelsReducer(
        state,
        selectDataPoint({ panelId: "panel-2", dimension: "region", value: "East", series: "cost" }),
      );

      const afterDelete = panelsReducer(
        state,
        deletePanel.fulfilled("panel-1", "req-1", {
          panelId: "panel-1",
          dashboardId: "dashboard-1",
        }),
      );

      expect(afterDelete.interactionState["panel-2"]).toMatchObject({ value: "East" });
    });

    it("fetchPanels.pending (dashboard switch) clears every panel's selection", () => {
      let state = panelsReducer(
        undefined,
        selectDataPoint({
          panelId: "panel-1",
          dimension: "quarter",
          value: "Q1",
          series: "revenue",
        }),
      );
      state = panelsReducer(
        state,
        selectDataPoint({ panelId: "panel-2", dimension: "region", value: "East", series: "cost" }),
      );
      expect(Object.keys(state.interactionState)).toHaveLength(2);

      const afterSwitch = panelsReducer(state, fetchPanels.pending("req-2", "dashboard-2"));

      expect(afterSwitch.interactionState).toEqual({});
    });
  });
});
