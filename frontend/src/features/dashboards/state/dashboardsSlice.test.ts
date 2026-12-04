import {
  applyProposal,
  createDashboard,
  dashboardsReducer,
  fetchDashboards,
  importDashboard,
  updateDashboardAppearance,
  updateDashboardLayout,
} from "./dashboardsSlice";
import { defaultMeta, defaultAppearance, defaultLayout } from "../test/dashboardsSliceFixtures";

jest.mock("../services/dashboardService", () =>
  require("../test/dashboardsSliceMockFactories").dashboardServiceMock(),
);

describe("dashboardsSlice", () => {
  it("selects the first dashboard in the response (backend guarantees lastUpdated desc order)", () => {
    const initialState = dashboardsReducer(undefined, { type: "@@INIT" });
    // Backend returns dashboards sorted by lastUpdated desc — most recently updated is first.
    const nextState = dashboardsReducer(
      initialState,
      fetchDashboards.fulfilled(
        [
          {
            id: "dashboard-2",
            name: "Executive",
            meta: {
              ...defaultMeta,
              lastUpdated: "2026-03-14T13:00:00Z",
            },
            appearance: defaultAppearance,
            layout: defaultLayout,
          },
          {
            id: "dashboard-1",
            name: "Operations",
            meta: {
              ...defaultMeta,
              lastUpdated: "2026-03-14T12:00:00Z",
            },
            appearance: defaultAppearance,
            layout: defaultLayout,
          },
        ],
        "request-id",
        undefined,
      ),
    );

    expect(nextState.items).toHaveLength(2);
    expect(nextState.selectedDashboardId).toBe("dashboard-2");
    expect(nextState.status).toBe("succeeded");
  });

  it("preserves the selected dashboard when it still exists in refreshed data", () => {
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
            meta: {
              ...defaultMeta,
              lastUpdated: "2026-03-14T13:00:00Z",
            },
            appearance: defaultAppearance,
            layout: defaultLayout,
          },
        ],
        "request-id",
        undefined,
      ),
    );
    const nextState = dashboardsReducer(
      {
        ...initialState,
        selectedDashboardId: "dashboard-1",
      },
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
            meta: {
              ...defaultMeta,
              lastUpdated: "2026-03-14T14:00:00Z",
            },
            appearance: defaultAppearance,
            layout: defaultLayout,
          },
        ],
        "request-id-2",
        undefined,
      ),
    );

    expect(nextState.selectedDashboardId).toBe("dashboard-1");
  });

  it("stores an error when dashboard loading fails", () => {
    const initialState = dashboardsReducer(undefined, { type: "@@INIT" });
    const nextState = dashboardsReducer(
      initialState,
      fetchDashboards.rejected(null, "request-id", undefined, "Failed to load dashboards."),
    );

    expect(nextState.status).toBe("failed");
    expect(nextState.error).toBe("Failed to load dashboards.");
  });

  it("replaces the updated dashboard appearance after a save", () => {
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

    const nextState = dashboardsReducer(
      initialState,
      updateDashboardAppearance.fulfilled(
        {
          id: "dashboard-1",
          name: "Operations",
          meta: {
            ...defaultMeta,
            lastUpdated: "2026-03-14T02:00:00Z",
          },
          appearance: {
            background: "#123456",
            gridBackground: "#234567",
          },
          layout: defaultLayout,
        },
        "request-id-2",
        {
          dashboardId: "dashboard-1",
          appearance: {
            background: "#123456",
            gridBackground: "#234567",
          },
        },
      ),
    );

    expect(nextState.items[0].appearance.background).toBe("#123456");
    expect(nextState.items[0].appearance.gridBackground).toBe("#234567");
    expect(nextState.items[0].meta.lastUpdated).toBe("2026-03-14T02:00:00Z");
  });

  it("replaces the updated dashboard layout after a save", () => {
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

    const nextState = dashboardsReducer(
      initialState,
      updateDashboardLayout.fulfilled(
        {
          id: "dashboard-1",
          name: "Operations",
          meta: {
            ...defaultMeta,
            lastUpdated: "2026-03-14T03:00:00Z",
          },
          appearance: defaultAppearance,
          layout: {
            lg: [{ panelId: "panel-1", x: 2, y: 1, w: 4, h: 6 }],
            md: [{ panelId: "panel-1", x: 1, y: 0, w: 5, h: 5 }],
            sm: [{ panelId: "panel-1", x: 0, y: 0, w: 3, h: 5 }],
            xs: [{ panelId: "panel-1", x: 0, y: 0, w: 2, h: 5 }],
          },
        },
        "request-id-3",
        {
          dashboardId: "dashboard-1",
          layout: {
            lg: [{ panelId: "panel-1", x: 2, y: 1, w: 4, h: 6 }],
            md: [{ panelId: "panel-1", x: 1, y: 0, w: 5, h: 5 }],
            sm: [{ panelId: "panel-1", x: 0, y: 0, w: 3, h: 5 }],
            xs: [{ panelId: "panel-1", x: 0, y: 0, w: 2, h: 5 }],
          },
          // The store still holds what was sent, so the response is adopted (HEL-1230).
          sentLayout: defaultLayout,
        },
      ),
    );

    expect(nextState.items[0].layout.lg[0]).toMatchObject({
      panelId: "panel-1",
      x: 2,
      y: 1,
      w: 4,
      h: 6,
    });
    expect(nextState.items[0].meta.lastUpdated).toBe("2026-03-14T03:00:00Z");
  });

  it("adds a created dashboard and selects it", () => {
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

    const nextState = dashboardsReducer(
      initialState,
      createDashboard.fulfilled(
        {
          id: "dashboard-2",
          name: "Executive",
          meta: {
            ...defaultMeta,
            lastUpdated: "2026-03-14T05:00:00Z",
          },
          appearance: defaultAppearance,
          layout: defaultLayout,
        },
        "request-id-4",
        { name: "Executive" },
      ),
    );

    expect(nextState.items).toHaveLength(2);
    expect(nextState.items[1].name).toBe("Executive");
    expect(nextState.selectedDashboardId).toBe("dashboard-2");
  });

  it("adds the imported dashboard and selects it on importDashboard.fulfilled", () => {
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

    const nextState = dashboardsReducer(
      initialState,
      importDashboard.fulfilled(
        {
          dashboard: {
            id: "dashboard-imported",
            name: "Operations",
            meta: defaultMeta,
            appearance: defaultAppearance,
            layout: defaultLayout,
          },
          panels: [],
        },
        "req-import",
        {
          version: 1,
          dashboard: {
            name: "Operations",
            appearance: {},
            layout: defaultLayout,
          },
          panels: [],
        },
      ),
    );

    expect(nextState.items).toHaveLength(2);
    expect(nextState.items[1].id).toBe("dashboard-imported");
    expect(nextState.selectedDashboardId).toBe("dashboard-imported");
  });

  // HEL-290 — applying a proposal must update the dashboards list in the same
  // dispatch cycle (the sidebar was stale because the old flow relied on a
  // condition-blocked fetchDashboards refetch).
  it("appends the applied dashboard and selects it on applyProposal.fulfilled", () => {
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

    const nextState = dashboardsReducer(
      initialState,
      applyProposal.fulfilled(
        {
          dashboard: {
            id: "dashboard-applied",
            name: "Applied overview",
            meta: defaultMeta,
            appearance: defaultAppearance,
            layout: defaultLayout,
          },
          panels: [],
        },
        "req-apply",
        { dashboardName: "Applied overview", panels: [] },
      ),
    );

    expect(nextState.items).toHaveLength(2);
    expect(nextState.items[1].id).toBe("dashboard-applied");
    expect(nextState.selectedDashboardId).toBe("dashboard-applied");
  });
});
