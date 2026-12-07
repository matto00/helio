import { fireEvent, screen, within } from "@testing-library/react";

import { DashboardAccessProvider } from "../../../dashboards/state/dashboardAccessContext";
import type { DashboardAccessRole } from "../../../dashboards/types/dashboard";
import { defaultDashboardLayout } from "../../../dashboards/state/dashboardLayout";
import { makeOutputPanel } from "../../../../test/panelFixtures";
import { renderWithStore } from "../../../../test/renderWithStore";
import { ownDashboardsInThisFile } from "../../../../test/seedOwnedDashboard";
import { getOutputById } from "../../../pipelines/services/outputService";
import { usePanelData } from "../../hooks/usePanelData";
import type { Panel } from "../../types/panel";
import { PanelDetailModal } from "../detailModal/PanelDetailModal";
import { DesktopPanelGrid } from "../grid/DesktopPanelGrid";
import { MobilePanelStack } from "../grid/MobilePanelStack";

// HEL-1863: a panel listed with `outputAccess: "removed"` shows its state in place and requests nothing from any
// entry point; the three role copies; no Fullscreen / detail-opening item; the owner (only) can rebind.
ownDashboardsInThisFile("d1");

jest.mock("../../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../../pipelines/services/outputService"),
  getOutputById: jest.fn(() => Promise.reject(new Error("stub"))),
  getAssertionStatus: jest.fn(() => Promise.reject(new Error("stub"))),
}));
jest.mock("../../hooks/usePanelData", () => ({
  usePanelData: jest.fn(() => ({
    data: null,
    rawRows: null,
    headers: null,
    isLoading: false,
    error: null,
    noData: true,
    refresh: jest.fn(),
  })),
}));
jest.mock("../../hooks/usePanelPolling", () => ({ usePanelPolling: jest.fn() }));
// The swap picker lists the caller's OWN Outputs; stood in here so the test sees no request at all.
jest.mock("../../hooks/useOutputPickerData", () => ({
  useOutputPickerData: () => ({
    groups: [],
    isLoading: false,
    error: null,
    hasPlacementCountError: false,
  }),
}));
jest.mock("../../services/panelService", () => ({
  fetchPanels: jest.fn(),
  updatePanelsBatch: jest.fn(),
  updatePanelTitle: jest.fn(),
}));
jest.mock("../../../dashboards/services/dashboardService", () => ({
  fetchDashboards: jest.fn(),
  updateDashboardLayout: jest.fn(),
}));

const removed = {
  ...makeOutputPanel({ id: "gone", dashboardId: "d1", title: "Revenue" }),
  outputAccess: "removed",
} as Panel;
const layout = {
  ...defaultDashboardLayout,
  lg: [{ panelId: "gone", x: 0, y: 0, w: 4, h: 5 }],
  md: [{ panelId: "gone", x: 0, y: 0, w: 4, h: 5 }],
  sm: [{ panelId: "gone", x: 0, y: 0, w: 4, h: 5 }],
  xs: [{ panelId: "gone", x: 0, y: 0, w: 2, h: 4 }],
};
const preloaded = {
  dashboards: { items: [{ id: "d1", name: "D", layout }] },
  panels: { items: [removed], status: "succeeded" as const, loadedDashboardId: "d1" },
};

function renderDesktop(role: DashboardAccessRole) {
  return renderWithStore(
    <DashboardAccessProvider role={role}>
      <DesktopPanelGrid
        dashboardId="d1"
        layout={layout}
        panels={[removed]}
        zoomLevel={1}
        width={900}
        registerLayoutFlush={jest.fn()}
      />
    </DashboardAccessProvider>,
    preloaded,
  );
}

function openMenu() {
  fireEvent.click(screen.getByRole("button", { name: /panel actions/i }));
}

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
  jest.mocked(getOutputById).mockClear();
  jest.mocked(usePanelData).mockClear();
});

describe("a removed Output panel on the desktop grid", () => {
  it("shows the owner the access-removed state with delete and rebind, and requests nothing", () => {
    renderDesktop("owner");
    expect(screen.getByText("Access removed")).toBeInTheDocument();
    expect(screen.getByText(/Delete the panel or bind it to another Output\./)).toBeInTheDocument();
    expect(usePanelData).not.toHaveBeenCalled();
    expect(getOutputById).not.toHaveBeenCalled();
    openMenu();
    const menu = screen.getAllByRole("menuitem").map((i) => i.textContent);
    expect(menu).toEqual(["Rename", "Bind to another Output", "Delete"]);
    expect(screen.queryByRole("button", { name: /Fullscreen/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Refresh/ })).not.toBeInTheDocument();
  });

  it("centres the state in the card's flex body like the live in-card states, and the card does not invite a click", () => {
    const { container } = renderDesktop("owner");
    const body = screen.getByText("Access removed").closest(".panel-content");
    expect(body).toHaveClass("panel-content", "panel-content--state");
    expect(body?.parentElement).toHaveClass("panel-grid-card", "panel-grid-card--removed");
    expect(container.querySelector(".lucide-lock")).toBeInTheDocument();
  });

  it("shows an editor delete but no rebind", () => {
    renderDesktop("editor");
    expect(screen.getByText(/Delete the panel\./)).toBeInTheDocument();
    expect(screen.queryByText(/bind it to another Output/)).not.toBeInTheDocument();
    openMenu();
    expect(screen.getAllByRole("menuitem").map((i) => i.textContent)).toEqual(["Rename", "Delete"]);
  });

  it("shows a viewer the state with no actions and no menu", () => {
    renderDesktop("viewer");
    expect(screen.getByText("Access removed")).toBeInTheDocument();
    expect(screen.getByText(/no longer has access to its data\./)).toBeInTheDocument();
    expect(screen.queryByText(/Delete the panel/)).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /panel actions/i })).not.toBeInTheDocument();
  });

  it("opens no detail view when the card is clicked", () => {
    const { container } = renderDesktop("owner");
    fireEvent.click(container.querySelector(".panel-grid-card") as HTMLElement);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(getOutputById).not.toHaveBeenCalled();
  });

  it("owner rebind opens the Output picker without any request for the removed Output", () => {
    renderDesktop("owner");
    openMenu();
    fireEvent.click(within(screen.getByRole("menu")).getByText("Bind to another Output"));
    expect(screen.getByRole("dialog")).toBeInTheDocument();
    expect(getOutputById).not.toHaveBeenCalledWith("output-1");
  });
});

describe("a removed Output panel on the phone stack", () => {
  it("shows the state with no data request", () => {
    renderWithStore(
      <DashboardAccessProvider role="owner">
        <MobilePanelStack panels={[removed]} layout={layout} containerWidth={390} />
      </DashboardAccessProvider>,
      preloaded,
    );
    expect(screen.getByText("Access removed")).toBeInTheDocument();
    expect(usePanelData).not.toHaveBeenCalled();
    expect(getOutputById).not.toHaveBeenCalled();
  });
});

describe("the detail modal guard", () => {
  it("renders the removed state and requests nothing if reached for a removed panel", () => {
    renderWithStore(
      <DashboardAccessProvider role="owner">
        <PanelDetailModal panel={removed} onClose={jest.fn()} />
      </DashboardAccessProvider>,
      preloaded,
    );
    expect(screen.getByText("Access removed")).toBeInTheDocument();
    expect(usePanelData).not.toHaveBeenCalled();
    expect(getOutputById).not.toHaveBeenCalled();
  });
});
