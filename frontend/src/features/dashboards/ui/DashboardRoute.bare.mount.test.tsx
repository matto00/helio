// HEL-2185 (CI finding): the redirect from bare /dashboards to /dashboards/<id> must not remount the panel list. `/dashboards`
// and `/dashboards/:id` are two route elements; if their element types differ, react-router unmounts one grid and mounts
// another AFTER the grid has rendered, so a user (and the e2e specs iterating panel cards) loses the nodes they were using.

import { waitFor } from "@testing-library/react";

import { mountRoutes, urlPath } from "../../../test/dashboardRouteHarness";

const mockPanelList = { mounts: 0, unmounts: 0 };

jest.mock("../../panels/ui/PanelList", () => {
  const { useEffect } = jest.requireActual<typeof import("react")>("react");
  return {
    PanelList: () => {
      useEffect(() => {
        mockPanelList.mounts += 1;
        return () => {
          mockPanelList.unmounts += 1;
        };
      }, []);
      return <p>panel list</p>;
    },
  };
});
jest.mock("../tabs/dashboardChangesService", () => ({ fetchDashboardChanges: jest.fn() }));
jest.mock("../../auth/services/authService", () => ({
  patchShellPreferencesRequest: jest.fn().mockResolvedValue(undefined),
}));
jest.mock("../../panels/services/panelService", () => ({ fetchPanels: jest.fn() }));

afterEach(() => {
  window.history.pushState({}, "", "/");
  mockPanelList.mounts = 0;
  mockPanelList.unmounts = 0;
});

describe("the bare /dashboards redirect keeps the panel list mounted", () => {
  it("RED: bare /dashboards with A selected redirects to /dashboards/A with one mount and no unmount", async () => {
    mountRoutes({ path: "/dashboards", selected: "A" });
    await waitFor(() => expect(urlPath()).toBe("/dashboards/A"));
    expect(mockPanelList).toEqual({ mounts: 1, unmounts: 0 });
  });
});
