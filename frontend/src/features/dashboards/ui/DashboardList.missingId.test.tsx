import { act, screen } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import {
  applyProposal,
  createDashboard,
  dashboardUpserted,
  duplicateDashboard,
  fetchDashboards,
  importDashboard,
} from "../state/dashboardsSlice";
import { DashboardList } from "./DashboardList";
import { defaultMeta } from "../test/DashboardListFixtures";

// HEL-2135 D3: a response with no dashboard id must not enter the dashboard list. A row with `id === undefined` made
// `DashboardListRow` compare `undefined === undefined` and read a property of null, and the rail sits outside every
// ErrorBoundary, so the whole app unmounted (evaluation-1). The real DashboardList is mounted here.

jest.mock("../services/dashboardFolderService", () =>
  require("../test/DashboardListMockFactories").dashboardFolderServiceMock(),
);
jest.mock("../services/dashboardService", () =>
  require("../test/DashboardListMockFactories").dashboardServiceMock(),
);

const real = {
  id: "dashboard-1",
  name: "Operations",
  accessRole: "owner" as const,
  meta: defaultMeta,
};
// What a response with no id looks like at runtime: the typed `id` is simply absent.
const idLess = { name: "no id", accessRole: "owner", meta: defaultMeta } as never;
const wrapped = { dashboard: idLess, panels: [] } as never;

describe("DashboardList after a response with no dashboard id", () => {
  it.each([
    ["createDashboard.fulfilled", () => createDashboard.fulfilled(idLess, "r", { name: "n" })],
    [
      "duplicateDashboard.fulfilled",
      () => duplicateDashboard.fulfilled(wrapped, "r", "dashboard-1"),
    ],
    ["importDashboard.fulfilled", () => importDashboard.fulfilled(wrapped, "r", {} as never)],
    ["applyProposal.fulfilled", () => applyProposal.fulfilled(wrapped, "r", {} as never)],
    ["dashboardUpserted", () => dashboardUpserted(idLess)],
  ])("%s keeps the rail mounted and adds no row", (_name, action) => {
    const { store, container } = renderWithStore(<DashboardList />, {
      dashboards: { items: [real], selectedDashboardId: "dashboard-1", status: "succeeded" },
      panels: { items: [] },
    });
    act(() => {
      store.dispatch(action());
    });
    expect(store.getState().dashboards.items).toHaveLength(1);
    expect(container.innerHTML).not.toBe("");
    expect(screen.getByRole("button", { name: "Operations" })).toBeInTheDocument();
  });

  it("fetchDashboards.fulfilled drops an item with no id and keeps the rail mounted", () => {
    const { store } = renderWithStore(<DashboardList />, {
      dashboards: { items: [], status: "loading" },
      panels: { items: [] },
    });
    act(() => {
      store.dispatch(
        fetchDashboards.fulfilled([real, idLess, { ...real, id: "undefined" }] as never, "r"),
      );
    });
    expect(store.getState().dashboards.items.map((d: { id?: string }) => d.id)).toEqual([
      "dashboard-1",
    ]);
    expect(screen.getByRole("button", { name: "Operations" })).toBeInTheDocument();
  });
});
