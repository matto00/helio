// HEL-2185 design.md D2/D7: visiting bare /dashboards while a dashboard is selected names it in the URL (replace, state
// forwarded); a first run that already left the bare URL is not redirected back; hydration on the bare URL converges.

import { act, screen, waitFor } from "@testing-library/react";

import {
  back,
  click,
  mountRoutes,
  routerShows,
  selectedId,
  urlPath,
} from "../../../test/dashboardRouteHarness";
import { dash, testUser } from "../../../test/tabsTestStore";
import { fetchDashboards as fetchDashboardsRequest } from "../services/dashboardService";
import { fetchDashboards, setSelectedDashboardId } from "../state/dashboardsSlice";
import { fetchDashboardChanges } from "../tabs/dashboardChangesService";
import { patchShellPreferencesRequest } from "../../auth/services/authService";

jest.mock("../../panels/ui/PanelList", () => ({ PanelList: () => <p>panel list</p> }));
jest.mock("../services/dashboardService", () => ({
  ...jest.requireActual("../services/dashboardService"),
  fetchDashboards: jest.fn(),
}));
jest.mock("../tabs/dashboardChangesService", () => ({ fetchDashboardChanges: jest.fn() }));
jest.mock("../../auth/services/authService", () => ({
  patchShellPreferencesRequest: jest.fn().mockResolvedValue(undefined),
}));
jest.mock("../../panels/services/panelService", () => ({ fetchPanels: jest.fn() }));

afterEach(() => window.history.pushState({}, "", "/"));

describe("DashboardRoute on the bare /dashboards", () => {
  it("RED: bare /dashboards with A selected is replaced by /dashboards/A; pick B then Back shows A", async () => {
    const h = mountRoutes({ path: "/dashboards", selected: "A" });
    const start = window.history.length;
    await waitFor(() => expect(urlPath()).toBe("/dashboards/A"));
    expect(window.history.length).toBe(start); // replace, not push
    await click("list B");
    await routerShows("/dashboards/B");
    await back();
    await routerShows("/dashboards/A");
    await waitFor(() => expect(selectedId(h)).toBe("A"));
  });

  it("GUARD (mutation: redirect on null): nothing selected stays on bare /dashboards", async () => {
    mountRoutes({ path: "/dashboards", selected: null });
    await act(async () => undefined);
    expect(urlPath()).toBe("/dashboards");
    expect(screen.getByText("panel list")).toBeInTheDocument();
  });

  it("GUARD (mutation: drop the window.location check): a first run that pushed /dashboards/<new> keeps its state and is not bounced", async () => {
    const h = mountRoutes({ path: "/dashboards", selected: null });
    const result = { dashboardId: "C" };
    await act(async () => {
      // what useFirstRunBuild does: select, then navigate with the build result in the location state
      h.dispatch(setSelectedDashboardId("C"));
      window.history.pushState(
        { usr: { firstRun: result }, key: "k", idx: 1 },
        "",
        "/dashboards/C",
      );
      window.dispatchEvent(new PopStateEvent("popstate", { state: window.history.state }));
    });
    await routerShows("/dashboards/C");
    expect(screen.getByTestId("router-path").dataset.state).toContain("firstRun");
  });

  it("RED: the redirect forwards location.state", async () => {
    mountRoutes({ path: "/dashboards", selected: "A", state: { keep: "me" } });
    await routerShows("/dashboards/A");
    expect(screen.getByTestId("router-path").dataset.state).toContain("keep");
  });
});

describe("hydration on bare /dashboards", () => {
  it("RED: saved tabs [A, C] active C, landing default D, signals held: ends at /dashboards/C, tabs [A, C], no preference write", async () => {
    const list = [dash("A"), dash("B"), dash("C"), dash("D")];
    jest.mocked(fetchDashboardsRequest).mockResolvedValue(list);
    let release: () => void = () => undefined;
    jest.mocked(fetchDashboardChanges).mockReturnValue(
      new Promise((resolve) => {
        release = () => resolve({ serverNow: new Date().toISOString(), items: [] });
      }),
    );
    const h = mountRoutes({
      path: "/dashboards",
      dashboards: [],
      dashboardsStatus: "idle",
      selected: null,
      hydrated: false,
      tabs: [],
      activeId: null,
      user: testUser({ tabs: [{ id: "A" }, { id: "C" }], activeId: "C" }, "route-hydrate-user"),
    });
    const seen: Array<string | null> = [selectedId(h)];
    h.store.subscribe(() => {
      const value = selectedId(h);
      if (value !== seen[seen.length - 1]) seen.push(value);
    });
    await act(async () => {
      await h.dispatch(fetchDashboards());
    });
    await waitFor(() => expect(urlPath()).toBe("/dashboards/C"));
    await act(async () => release());
    await waitFor(() => expect(h.getState().dashboardTabs.hydrated).toBe(true));
    expect(urlPath()).toBe("/dashboards/C");
    expect(h.getState().dashboardTabs.tabs.map((t) => t.id)).toEqual(["A", "C"]);
    expect(h.getState().dashboardTabs.activeId).toBe("C");
    expect(seen.filter((v) => v !== null && v !== "C")).toEqual([]);
    expect(patchShellPreferencesRequest).not.toHaveBeenCalled();
  });
});
