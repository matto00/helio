import { StrictMode } from "react";

import { renderWithStore } from "../../../test/renderWithStore";
import { DashboardList } from "./DashboardList";

// HEL-1573 under React StrictMode (the app's real root, `main.tsx`): StrictMode renders each component function twice, so
// the row index handed to `useStaggeredEntrance` must come from the list's own render, never from a counter a child
// component advances while it renders (a second child render would carry the index past the staggered population and
// every row would get delay 0).

jest.mock("../services/dashboardFolderService", () => ({
  fetchDashboardFolders: jest.fn().mockResolvedValue({ folders: [], assignments: [] }),
  createDashboardFolder: jest.fn(),
  updateDashboardFolder: jest.fn(),
  deleteDashboardFolder: jest.fn(),
  moveDashboardToFolder: jest.fn(),
}));

jest.mock("../services/dashboardService", () => ({
  createDashboard: jest.fn(),
  deleteDashboard: jest.fn(),
  duplicateDashboard: jest.fn(),
  fetchDashboards: jest.fn(),
  renameDashboard: jest.fn(),
  updateDashboardAppearance: jest.fn(),
  updateDashboardLayout: jest.fn(),
}));

const meta = {
  createdBy: "system",
  createdAt: "2026-03-14T00:00:00Z",
  lastUpdated: "2026-03-14T00:00:00Z",
};

const dashboards = ["Ops", "Sales", "Growth", "Care", "Billing", "Legal"].map((name) => ({
  id: `id-${name}`,
  name,
  meta,
}));

describe("DashboardList stagger under StrictMode (HEL-1573)", () => {
  it("gives the rows 0..n-1 in order in the unfoldered list", () => {
    const { container } = renderWithStore(
      <StrictMode>
        <DashboardList />
      </StrictMode>,
      { dashboards: { items: dashboards, status: "succeeded" }, panels: { items: [] } },
    );
    const rows = [...container.querySelectorAll<HTMLElement>("li.dashboard-list__item--row")];
    expect(rows.map((row) => row.style.getPropertyValue("--motion-index"))).toEqual([
      "0",
      "1",
      "2",
      "3",
      "4",
      "5",
    ]);
  });
});
