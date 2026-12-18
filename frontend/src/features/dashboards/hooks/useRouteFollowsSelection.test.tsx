// HEL-2185 design.md D1/D3/D7: the URL follows the shown dashboard. Real `BrowserRouter` over jsdom history; nothing about
// navigation is mocked. Every case reads `window.location` / `window.history`, where a pick's entry really lands.
// Labels: RED = fails on main; GUARD = passes on main and on the fix, and is failable by the named mutation.

import { act, screen, waitFor } from "@testing-library/react";
import { flushSync } from "react-dom";

import {
  back,
  click,
  mountRoutes,
  routerShows,
  selectedId,
  urlPath,
} from "../../../test/dashboardRouteHarness";
import { dash, tab } from "../../../test/tabsTestStore";
import {
  dashboardRemoved,
  setSelectedDashboardId,
  dashboardUpserted,
} from "../state/dashboardsSlice";

jest.mock("../../panels/ui/PanelList", () => ({ PanelList: () => <p>panel list</p> }));
jest.mock("../tabs/dashboardChangesService", () => ({ fetchDashboardChanges: jest.fn() }));
jest.mock("../../auth/services/authService", () => ({
  patchShellPreferencesRequest: jest.fn().mockResolvedValue(undefined),
}));
jest.mock("../../panels/services/panelService", () => ({ fetchPanels: jest.fn() }));

afterEach(() => window.history.pushState({}, "", "/"));

describe("a pick changes the URL by one history entry", () => {
  it.each(["list", "chip", "palette"])(
    "RED: a %s pick from /dashboards/A lands on /dashboards/B and one Back returns to A",
    async (picker) => {
      const h = mountRoutes({ path: "/dashboards/A" });
      const start = window.history.length;
      await click(`${picker} B`);
      await waitFor(() => expect(urlPath()).toBe("/dashboards/B"));
      await routerShows("/dashboards/B");
      expect(window.history.length).toBe(start + 1);
      expect(selectedId(h)).toBe("B");
      await back();
      await waitFor(() => expect(urlPath()).toBe("/dashboards/A"));
      await routerShows("/dashboards/A");
      await waitFor(() => expect(selectedId(h)).toBe("A"));
    },
  );

  it("RED: a double pick (B, then C before the router renders B) ends at C with two entries; one Back gives B", async () => {
    const h = mountRoutes({ path: "/dashboards/A" });
    const start = window.history.length;
    await act(async () => {
      flushSync(() => {
        h.dispatch(setSelectedDashboardId("B"));
      });
      h.dispatch(setSelectedDashboardId("C"));
    });
    await waitFor(() => expect(urlPath()).toBe("/dashboards/C"));
    await routerShows("/dashboards/C");
    expect(selectedId(h)).toBe("C");
    expect(window.history.length).toBe(start + 2);
    await back();
    await waitFor(() => expect(urlPath()).toBe("/dashboards/B"));
    await waitFor(() => expect(selectedId(h)).toBe("B"));
  });

  it("GUARD (mutation: drop the committed-URL skip): chip pick adds exactly one entry, not two", async () => {
    mountRoutes({ path: "/dashboards/A" });
    const start = window.history.length;
    await click("chip B");
    await routerShows("/dashboards/B");
    expect(window.history.length).toBe(start + 1);
  });

  it("RED on main (its first pick needs the URL to follow); GUARD (mutation: make Back/Forward navigate): Back and Forward only follow the URL", async () => {
    const h = mountRoutes({ path: "/dashboards/A" });
    await click("list B");
    await routerShows("/dashboards/B");
    const length = window.history.length;
    await back();
    await routerShows("/dashboards/A");
    await waitFor(() => expect(selectedId(h)).toBe("A"));
    await act(async () => window.history.forward());
    await routerShows("/dashboards/B");
    await waitFor(() => expect(selectedId(h)).toBe("B"));
    expect(window.history.length).toBe(length);
  });
});

describe("disappearance and emptiness replace", () => {
  it("RED: removing the routed dashboard moves to its neighbour by replace", async () => {
    const h = mountRoutes({
      path: "/dashboards/A",
      selected: "A",
      tabs: [tab("A"), tab("B")],
      activeId: "A",
    });
    const length = window.history.length;
    await act(async () => {
      h.dispatch(dashboardRemoved("A"));
    });
    await waitFor(() => expect(urlPath()).toBe("/dashboards/B"));
    expect(selectedId(h)).toBe("B");
    expect(window.history.length).toBe(length);
  });

  it("RED: the selection becoming empty replaces the URL with /dashboards", async () => {
    const h = mountRoutes({ path: "/dashboards/A" });
    const length = window.history.length;
    await act(async () => {
      h.dispatch(setSelectedDashboardId(null));
    });
    await waitFor(() => expect(urlPath()).toBe("/dashboards"));
    expect(window.history.length).toBe(length);
  });
});

describe("unknown and left URLs", () => {
  it("GUARD (mutation: act on a load-time selection write): an unknown deep link stays Dashboard not found", async () => {
    const h = mountRoutes({ path: "/dashboards/X", selected: null });
    await act(async () => {
      h.dispatch(setSelectedDashboardId("A")); // the load target, previous value null
    });
    expect(screen.getByText("Dashboard not found")).toBeInTheDocument();
    expect(urlPath()).toBe("/dashboards/X");
  });

  it("RED: a pick made on the not-found page navigates to it", async () => {
    mountRoutes({ path: "/dashboards/X", selected: "A" });
    expect(screen.getByText("Dashboard not found")).toBeInTheDocument();
    await click("list B");
    await waitFor(() => expect(urlPath()).toBe("/dashboards/B"));
    await routerShows("/dashboards/B");
    expect(screen.getByText("panel list")).toBeInTheDocument();
  });

  it("GUARD (mutation: drop the selected === committed return): a pick that already navigated, on the not-found page, keeps the state it pushed", async () => {
    const h = mountRoutes({ path: "/dashboards/X", selected: "A" });
    expect(screen.getByText("Dashboard not found")).toBeInTheDocument();
    await act(async () => {
      // dispatch then navigate, to an id the list does not hold yet (a first run before the list refresh lands)
      h.dispatch(setSelectedDashboardId("N"));
      window.history.pushState(
        { usr: { firstRun: { dashboardId: "N" } }, key: "n", idx: 5 },
        "",
        "/dashboards/N",
      );
      window.dispatchEvent(new PopStateEvent("popstate", { state: window.history.state }));
    });
    await routerShows("/dashboards/N");
    expect(screen.getByTestId("router-path").dataset.state).toContain("firstRun");
  });

  it("GUARD C1(mutation: treat a null committed id as gone): a URL that left /dashboards/:id is kept", async () => {
    const h = mountRoutes({ path: "/dashboards/A" });
    window.history.pushState({}, "", "/chat"); // the router has not rendered it yet; DashboardRoute is still mounted
    const length = window.history.length;
    await act(async () => {
      h.dispatch(setSelectedDashboardId("B"));
    });
    expect(urlPath()).toBe("/chat");
    expect(window.history.length).toBe(length);
  });

  it("GUARD C2 (mutation: compute the committed id before the unchanged-selection return): a malformed URL never throws", async () => {
    const h = mountRoutes({ path: "/dashboards/A" });
    window.history.pushState({}, "", "/dashboards/%E0");
    const length = window.history.length;
    await act(async () => {
      h.dispatch(setSelectedDashboardId("B"));
    });
    await act(async () => {
      h.dispatch(dashboardUpserted(dash("D"))); // a re-run with the selection unchanged
    });
    expect(urlPath()).toBe("/dashboards/%E0");
    expect(window.history.length).toBe(length);
  });
});
