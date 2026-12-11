import { fireEvent, screen, waitFor, within } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import * as folderService from "../services/dashboardFolderService";
import { DashboardList } from "./DashboardList";

jest.mock("../services/dashboardFolderService");
jest.mock("../services/dashboardService", () => ({
  fetchDashboards: jest.fn(),
  createDashboard: jest.fn(),
  deleteDashboard: jest.fn(),
  duplicateDashboard: jest.fn(),
  exportDashboard: jest.fn(),
  importDashboard: jest.fn(),
  renameDashboard: jest.fn(),
  updateDashboardAppearance: jest.fn(),
  updateDashboardLayout: jest.fn(),
  repairDashboardLayout: jest.fn(),
}));

const service = jest.mocked(folderService);
const meta = {
  createdBy: "u",
  createdAt: "2026-01-01T00:00:00Z",
  lastUpdated: "2026-01-01T00:00:00Z",
};
const dashboards = ["Markets", "News"].map((name, i) => ({ id: `d-${i}`, name, meta }));
const daily = { id: "f-1", name: "Daily", collapsed: false, createdAt: "2026-01-01T00:00:00Z" };
const work = { id: "f-2", name: "Work", collapsed: false, createdAt: "2026-01-02T00:00:00Z" };

function transfer() {
  const store: Record<string, string> = {};
  return {
    setData: (type: string, value: string) => {
      store[type] = value;
    },
    getData: (type: string) => store[type] ?? "",
    effectAllowed: "",
    dropEffect: "",
  };
}

function renderList(assignments: { dashboardId: string; folderId: string }[]) {
  service.fetchDashboardFolders.mockResolvedValue({ folders: [daily, work], assignments });
  return renderWithStore(<DashboardList />, {
    dashboards: { items: dashboards, status: "succeeded", selectedDashboardId: null },
  });
}

describe("DashboardList drag to move", () => {
  beforeEach(() => jest.resetAllMocks());

  it("moves a dashboard to a folder when its row is dropped on the folder", async () => {
    service.moveDashboardToFolder.mockResolvedValue();
    renderList([{ dashboardId: "d-0", folderId: "f-1" }]);
    await screen.findByRole("region", { name: "Folder Daily" });
    const row = screen.getByRole("button", { name: "Markets" }).closest("li") as HTMLElement;
    expect(row).toHaveAttribute("draggable", "true");
    const dt = transfer();
    fireEvent.dragStart(row, { dataTransfer: dt });
    const target = screen.getByRole("region", { name: "Folder Work" });
    fireEvent.dragOver(target, { dataTransfer: dt });
    expect(target).toHaveClass("dashboard-list__folder--drop");
    fireEvent.drop(target, { dataTransfer: dt });
    await waitFor(() =>
      expect(
        within(screen.getByRole("region", { name: "Folder Work" })).getByRole("button", {
          name: "Markets",
        }),
      ).toBeInTheDocument(),
    );
    expect(service.moveDashboardToFolder).toHaveBeenCalledWith("d-0", "f-2");
  });

  it("unfiles a dashboard dropped on the Unfiled group", async () => {
    service.moveDashboardToFolder.mockResolvedValue();
    renderList([{ dashboardId: "d-0", folderId: "f-1" }]);
    await screen.findByRole("region", { name: "Folder Daily" });
    const dt = transfer();
    fireEvent.dragStart(screen.getByRole("button", { name: "Markets" }).closest("li")!, {
      dataTransfer: dt,
    });
    fireEvent.drop(screen.getByRole("region", { name: "Unfiled" }), { dataTransfer: dt });
    await waitFor(() => expect(service.moveDashboardToFolder).toHaveBeenCalledWith("d-0", null));
  });

  it("rolls back and reports a failed drag move", async () => {
    service.moveDashboardToFolder.mockRejectedValue(new Error("nope"));
    renderList([{ dashboardId: "d-0", folderId: "f-1" }]);
    await screen.findByRole("region", { name: "Folder Daily" });
    const dt = transfer();
    fireEvent.dragStart(screen.getByRole("button", { name: "Markets" }).closest("li")!, {
      dataTransfer: dt,
    });
    fireEvent.drop(screen.getByRole("region", { name: "Folder Work" }), { dataTransfer: dt });
    expect(await screen.findByText("Failed to move dashboard.")).toBeInTheDocument();
    expect(
      within(screen.getByRole("region", { name: "Folder Daily" })).getByRole("button", {
        name: "Markets",
      }),
    ).toBeInTheDocument();
  });
});
