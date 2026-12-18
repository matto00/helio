// HEL-2185: a Back pressed before react-router has rendered the location a pick pushed (the router applies it in a
// transition, Redux has already switched the view) pops to the entry whose route id never changed, so the route's own
// select-on-id effect never runs. The URL must still end up naming what is shown. No sleep sits before the Back: the pick
// and the Back share one act scope, so the pushed location is committed to history but not yet rendered.

import { act, waitFor } from "@testing-library/react";
import { flushSync } from "react-dom";

import { mountRoutes, selectedId, urlPath } from "../../../test/dashboardRouteHarness";
import { tab } from "../../../test/tabsTestStore";
import { closeTab } from "../tabs/dashboardTabsSlice";
import { setSelectedDashboardId } from "../state/dashboardsSlice";

jest.mock("../../panels/ui/PanelList", () => ({ PanelList: () => <p>panel list</p> }));
jest.mock("../tabs/dashboardChangesService", () => ({ fetchDashboardChanges: jest.fn() }));
jest.mock("../../auth/services/authService", () => ({
  patchShellPreferencesRequest: jest.fn().mockResolvedValue(undefined),
}));
jest.mock("../../panels/services/panelService", () => ({ fetchPanels: jest.fn() }));

afterEach(() => window.history.pushState({}, "", "/"));

/** What the browser does on Back, synchronously: the previous entry becomes current and `popstate` fires. jsdom's own
 *  `history.back()` is asynchronous, and act() would let the router render the pushed location before it lands. */
function popTo(path: string, entryState: unknown) {
  window.history.replaceState(entryState, "", path);
  window.dispatchEvent(new PopStateEvent("popstate", { state: entryState }));
}

describe("a Back before the router has rendered the pushed location", () => {
  it("RED: after a list pick of B and an immediate Back the URL is A and A is the selection", async () => {
    const h = mountRoutes({ path: "/dashboards/A" });
    const entryA = window.history.state;
    await act(async () => {
      flushSync(() => {
        h.dispatch(setSelectedDashboardId("B"));
      });
      expect(urlPath()).toBe("/dashboards/B"); // pushed, not yet rendered by the router
      popTo("/dashboards/A", entryA);
    });
    await waitFor(() => expect(urlPath()).toBe("/dashboards/A"));
    await waitFor(() => expect(selectedId(h)).toBe("A"));
  });

  it("GUARD (mutation: drop the known-id check): a Back onto a dashboard URL the user cannot see selects nothing", async () => {
    const h = mountRoutes({ path: "/dashboards/A" });
    await act(async () => {
      popTo("/dashboards/X", window.history.state);
    });
    expect(selectedId(h)).toBe("A");
  });

  it("RED: after a tab close to B and an immediate Back the URL is A and A is the selection", async () => {
    const h = mountRoutes({
      path: "/dashboards/A",
      selected: "A",
      tabs: [tab("A"), tab("B")],
      activeId: "A",
    });
    const entryA = window.history.state;
    await act(async () => {
      flushSync(() => {
        h.dispatch(closeTab("A"));
      });
      expect(urlPath()).toBe("/dashboards/B");
      popTo("/dashboards/A", entryA);
    });
    await waitFor(() => expect(urlPath()).toBe("/dashboards/A"));
    await waitFor(() => expect(selectedId(h)).toBe("A"));
  });
});
