import {
  applyProposal,
  createDashboard,
  dashboardRemoved,
  dashboardsReducer,
  dashboardUpserted,
  fetchDashboards,
  setDashboardLayoutLocally,
  setLayoutPending,
  updateDashboardLayout,
} from "./dashboardsSlice";
import { defaultMeta, defaultAppearance, defaultLayout } from "../test/dashboardsSliceFixtures";

jest.mock("../services/dashboardService", () =>
  require("../test/dashboardsSliceMockFactories").dashboardServiceMock(),
);

describe("dashboardsSlice", () => {
  it("leaves items and selection unchanged and carries the server message on applyProposal.rejected", () => {
    const initialState = dashboardsReducer(
      undefined,
      fetchDashboards.fulfilled(
        [
          {
            id: "dashboard-1",
            name: "Operations",
            meta: defaultMeta,
            appearance: defaultAppearance,
            layout: defaultLayout,
          },
        ],
        "request-id",
        undefined,
      ),
    );

    const action = applyProposal.rejected(
      new Error("Rejected"),
      "req-apply-fail",
      { dashboardName: "Applied overview", panels: [] },
      "Panel references an unknown DataType.",
    );
    const nextState = dashboardsReducer(initialState, action);

    expect(nextState.items).toEqual(initialState.items);
    expect(nextState.selectedDashboardId).toBe(initialState.selectedDashboardId);
    expect(action.payload).toBe("Panel references an unknown DataType.");
  });

  describe("setDashboardLayoutLocally", () => {
    const twoItemState = dashboardsReducer(
      undefined,
      fetchDashboards.fulfilled(
        [
          {
            id: "dashboard-1",
            name: "Operations",
            meta: defaultMeta,
            appearance: defaultAppearance,
            layout: defaultLayout,
          },
          {
            id: "dashboard-2",
            name: "Executive",
            meta: defaultMeta,
            appearance: defaultAppearance,
            layout: defaultLayout,
          },
        ],
        "req",
        undefined,
      ),
    );

    const newLayout = { lg: [{ panelId: "p1", x: 1, y: 1, w: 3, h: 3 }], md: [], sm: [], xs: [] };

    it("updates the layout for the specified dashboard", () => {
      const nextState = dashboardsReducer(
        twoItemState,
        setDashboardLayoutLocally({ dashboardId: "dashboard-1", layout: newLayout }),
      );
      const updated = nextState.items.find((d) => d.id === "dashboard-1");
      expect(updated?.layout).toEqual(newLayout);
    });

    it("does not affect other dashboards", () => {
      const nextState = dashboardsReducer(
        twoItemState,
        setDashboardLayoutLocally({ dashboardId: "dashboard-1", layout: newLayout }),
      );
      const other = nextState.items.find((d) => d.id === "dashboard-2");
      expect(other?.layout).toEqual(defaultLayout);
    });

    it("does nothing when dashboardId is not found", () => {
      const nextState = dashboardsReducer(
        twoItemState,
        setDashboardLayoutLocally({ dashboardId: "nonexistent", layout: newLayout }),
      );
      expect(nextState.items).toEqual(twoItemState.items);
    });
  });

  it("updates dashboard layout in state after updateDashboardLayout.fulfilled", () => {
    const initialState = dashboardsReducer(
      undefined,
      fetchDashboards.fulfilled(
        [
          {
            id: "dashboard-1",
            name: "Operations",
            meta: defaultMeta,
            appearance: defaultAppearance,
            layout: defaultLayout,
          },
        ],
        "request-id",
        undefined,
      ),
    );

    const updatedLayout = {
      lg: [{ panelId: "panel-1", x: 0, y: 0, w: 6, h: 5 }],
      md: [],
      sm: [],
      xs: [],
    };

    const nextState = dashboardsReducer(
      initialState,
      updateDashboardLayout.fulfilled(
        {
          id: "dashboard-1",
          name: "Operations",
          meta: { ...defaultMeta, lastUpdated: "2026-04-30T10:00:00Z" },
          appearance: defaultAppearance,
          layout: updatedLayout,
        },
        "request-layout",
        { dashboardId: "dashboard-1", layout: updatedLayout, sentLayout: defaultLayout },
      ),
    );

    expect(nextState.items[0].layout.lg).toHaveLength(1);
    expect(nextState.items[0].layout.lg[0]).toMatchObject({
      panelId: "panel-1",
      x: 0,
      y: 0,
      w: 6,
      h: 5,
    });
    expect(nextState.items[0].meta.lastUpdated).toBe("2026-04-30T10:00:00Z");
  });

  describe("updateDashboardLayout.fulfilled vs a newer local layout (HEL-1230)", () => {
    const sent = { ...defaultLayout, lg: [{ panelId: "panel-1", x: 2, y: 0, w: 4, h: 5 }] };
    const newer = { ...defaultLayout, lg: [{ panelId: "panel-1", x: 6, y: 0, w: 4, h: 5 }] };
    const response = {
      id: "dashboard-1",
      name: "Renamed by server",
      meta: { ...defaultMeta, lastUpdated: "2026-05-01T10:00:00Z" },
      appearance: defaultAppearance,
      layout: sent,
    };
    const seed = (local: typeof sent) => {
      let state = dashboardsReducer(
        undefined,
        fetchDashboards.fulfilled(
          [
            {
              id: "dashboard-1",
              name: "Operations",
              meta: defaultMeta,
              appearance: defaultAppearance,
              layout: local,
            },
          ],
          "r",
          undefined,
        ),
      );
      state = dashboardsReducer(state, setLayoutPending(true));
      return state;
    };
    const arg = { dashboardId: "dashboard-1", layout: { lg: sent.lg }, sentLayout: sent };

    it("adopts the response and clears pending when the local layout still equals what was sent", () => {
      const next = dashboardsReducer(
        seed({ ...sent, lg: [...sent.lg] }),
        updateDashboardLayout.fulfilled(response, "q", arg),
      );
      expect(next.items[0]).toBe(response);
      expect(next.hasPendingLayout).toBe(false);
    });

    it("keeps the newer local layout by reference, updates other fields, leaves pending set", () => {
      const state = seed(newer);
      const localRef = state.items[0].layout;
      const next = dashboardsReducer(state, updateDashboardLayout.fulfilled(response, "q", arg));
      expect(next.items[0].layout).toBe(localRef);
      expect(next.items[0].layout.lg[0].x).toBe(6);
      expect(next.items[0].name).toBe("Renamed by server");
      expect(next.items[0].meta.lastUpdated).toBe("2026-05-01T10:00:00Z");
      expect(next.hasPendingLayout).toBe(true);
    });
  });

  // ── HEL-1119: createDashboard/fetchDashboards race ──────────────────────
  // A concurrent `fetchDashboards` list refetch can resolve to the client
  // AFTER the create request commits server-side but BEFORE the create
  // response itself reaches the client (e.g. the POST response is slower on
  // the wire than a GET fired moments later). In that ordering,
  // `fetchDashboards.fulfilled` replaces `items` with a list that ALREADY
  // contains the new dashboard row, and the subsequent `createDashboard.
  // fulfilled` then blindly pushes the same dashboard again.
  describe("createDashboard / fetchDashboards race (HEL-1119)", () => {
    const newDashboard = {
      id: "dashboard-2",
      name: "Executive",
      meta: { ...defaultMeta, lastUpdated: "2026-03-14T05:00:00Z" },
      appearance: defaultAppearance,
      layout: defaultLayout,
    };

    it("does not duplicate the dashboard when a list refetch (already containing it) resolves before the create response", () => {
      const initialState = dashboardsReducer(
        undefined,
        fetchDashboards.fulfilled(
          [
            {
              id: "dashboard-1",
              name: "Operations",
              meta: defaultMeta,
              appearance: defaultAppearance,
              layout: defaultLayout,
            },
          ],
          "request-id",
          undefined,
        ),
      );

      // The concurrent refetch resolves first; its payload already includes
      // the new dashboard because the create had already committed
      // server-side by the time this GET was served.
      const afterRefetch = dashboardsReducer(
        initialState,
        fetchDashboards.fulfilled(
          [
            {
              id: "dashboard-1",
              name: "Operations",
              meta: defaultMeta,
              appearance: defaultAppearance,
              layout: defaultLayout,
            },
            newDashboard,
          ],
          "request-id-2",
          undefined,
        ),
      );

      // The create thunk's own response then finally resolves for the same
      // dashboard.
      const afterCreate = dashboardsReducer(
        afterRefetch,
        createDashboard.fulfilled(newDashboard, "request-id-3", { name: "Executive" }),
      );

      const matches = afterCreate.items.filter((d) => d.id === newDashboard.id);
      expect(matches).toHaveLength(1);
      expect(afterCreate.items).toHaveLength(2);
    });
  });

  // ── dashboardUpserted / dashboardRemoved (HEL-408, patch-set apply's
  // post-Accept cache invalidation — no dedicated thunk of its own to hang
  // an `extraReducers` case off, unlike every other mutation above) ────────

  describe("dashboardUpserted", () => {
    it("replaces an existing dashboard by id, field-for-field", () => {
      const initialState = dashboardsReducer(
        undefined,
        fetchDashboards.fulfilled(
          [
            {
              id: "dashboard-1",
              name: "Operations",
              meta: defaultMeta,
              appearance: defaultAppearance,
              layout: defaultLayout,
            },
          ],
          "request-id",
          undefined,
        ),
      );

      const renamed = {
        id: "dashboard-1",
        name: "Renamed via patch set",
        meta: { ...defaultMeta, lastUpdated: "2026-05-01T00:00:00Z" },
        appearance: defaultAppearance,
        layout: defaultLayout,
      };
      const nextState = dashboardsReducer(initialState, dashboardUpserted(renamed));

      expect(nextState.items).toHaveLength(1);
      expect(nextState.items[0]).toEqual(renamed);
    });

    it("appends a new dashboard when its id is not already cached", () => {
      const initialState = dashboardsReducer(undefined, { type: "@@INIT" });
      const created = {
        id: "dashboard-new",
        name: "New via patch set",
        meta: defaultMeta,
        appearance: defaultAppearance,
        layout: defaultLayout,
      };
      const nextState = dashboardsReducer(initialState, dashboardUpserted(created));

      expect(nextState.items).toEqual([created]);
    });
  });

  describe("dashboardRemoved", () => {
    it("removes the dashboard by id and reselects the next most-recent one", () => {
      const initialState = dashboardsReducer(
        undefined,
        fetchDashboards.fulfilled(
          [
            {
              id: "dashboard-1",
              name: "Operations",
              meta: defaultMeta,
              appearance: defaultAppearance,
              layout: defaultLayout,
            },
            {
              id: "dashboard-2",
              name: "Executive",
              meta: defaultMeta,
              appearance: defaultAppearance,
              layout: defaultLayout,
            },
          ],
          "request-id",
          undefined,
        ),
      );
      expect(initialState.selectedDashboardId).toBe("dashboard-1");

      const nextState = dashboardsReducer(initialState, dashboardRemoved("dashboard-1"));

      expect(nextState.items.map((d) => d.id)).toEqual(["dashboard-2"]);
      expect(nextState.selectedDashboardId).toBe("dashboard-2");
    });

    it("leaves selection unchanged when the removed dashboard was not selected", () => {
      const initialState = dashboardsReducer(
        undefined,
        fetchDashboards.fulfilled(
          [
            {
              id: "dashboard-1",
              name: "Operations",
              meta: defaultMeta,
              appearance: defaultAppearance,
              layout: defaultLayout,
            },
            {
              id: "dashboard-2",
              name: "Executive",
              meta: defaultMeta,
              appearance: defaultAppearance,
              layout: defaultLayout,
            },
          ],
          "request-id",
          undefined,
        ),
      );

      const nextState = dashboardsReducer(initialState, dashboardRemoved("dashboard-2"));

      expect(nextState.items.map((d) => d.id)).toEqual(["dashboard-1"]);
      expect(nextState.selectedDashboardId).toBe("dashboard-1");
    });
  });
});
