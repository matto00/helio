import { screen, within } from "@testing-library/react";
import {
  createPanel as createPanelRequest,
  fetchPanels as fetchPanelsRequest,
} from "../services/panelService";
import { createDashboard as createDashboardRequest } from "../../dashboards/services/dashboardService";
import { renderWithStore } from "../../../test/renderWithStore";
import { PanelGrid } from "./grid/PanelGrid";
import { PanelList } from "./PanelList";
import {
  defaultMeta,
  defaultDashboardAppearance,
  defaultDashboardLayout,
  defaultPanelAppearance,
} from "../test/PanelListHelpers";

// PanelCreationModal uses <dialog> showModal/close which jsdom doesn't implement.
// Stub showModal to set the `open` attribute so dialog contents are accessible.
beforeEach(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

jest.mock("./grid/PanelGrid", () => {
  const React = require("react") as typeof import("react");
  return {
    PanelGrid: jest.fn(
      ({ panels }: { panels: { id: string; title: string }[]; zoomLevel?: number }) =>
        React.createElement(
          "div",
          null,
          ...panels.map((p) =>
            React.createElement(
              "div",
              { key: p.id },
              React.createElement("h3", null, p.title),
              React.createElement("button", {
                type: "button",
                "aria-label": `Move ${p.title} panel`,
              }),
              React.createElement("button", {
                type: "button",
                "aria-label": `${p.title} panel actions`,
              }),
            ),
          ),
        ),
    ),
  };
});

const MockPanelGrid = jest.mocked(PanelGrid);

jest.mock("../services/panelService", () => ({
  createPanel: jest.fn(),
  fetchPanels: jest.fn(),
  updatePanelAppearance: jest.fn(),
}));

jest.mock("../../dashboards/services/dashboardService", () => ({
  createDashboard: jest.fn(),
}));

// HEL-1600 -- stands in for GET /api/pipelines, which this test reaches but does not exercise
// (the network guard fails an unmocked request); rejects (a plain Error) in place of the AxiosError network failure.
jest.mock("../../pipelines/services/pipelineService", () => ({
  ...jest.requireActual("../../pipelines/services/pipelineService"),
  getPipelines: jest.fn(() =>
    Promise.reject(new Error("getPipelines: unmocked request stubbed (HEL-1600)")),
  ),
}));

// HEL-1600 -- stands in for GET /api/data-sources, which this test reaches but does not exercise
// (the network guard fails an unmocked request); rejects (a plain Error) in place of the AxiosError network failure.
jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  fetchSources: jest.fn(() =>
    Promise.reject(new Error("fetchSources: unmocked request stubbed (HEL-1600)")),
  ),
}));

jest.mock("../../auth/services/authService", () => ({
  updateUserPreferencesRequest: jest.fn().mockResolvedValue({ accentColor: null, zoomLevels: {} }),
}));

const createPanelMock = jest.mocked(createPanelRequest);

const fetchPanelsMock = jest.mocked(fetchPanelsRequest);

const createDashboardMock = jest.mocked(createDashboardRequest);

describe("PanelList", () => {
  beforeEach(() => {
    MockPanelGrid.mockClear();
    createPanelMock.mockReset();
    fetchPanelsMock.mockReset();
    createDashboardMock.mockReset();
  });

  it("renders an error fallback when panel loading fails", () => {
    renderWithStore(<PanelList />, {
      dashboards: {
        items: [
          {
            id: "dashboard-1",
            name: "Operations",
            meta: defaultMeta,
            appearance: defaultDashboardAppearance,
            layout: defaultDashboardLayout,
          },
        ],
        selectedDashboardId: "dashboard-1",
      },
      panels: {
        items: [],
        loadedDashboardId: "dashboard-1",
        status: "failed",
        error: "Failed to load panels.",
      },
    });

    expect(screen.getByText("Failed to load panels.")).toBeInTheDocument();
  });

  // HEL-1773: a viewer grantee cannot add a panel, so the empty state offers no "Add panel" action and
  // PanelList provides the caller's role to every panel component below it.
  it.each([
    ["owner", true],
    ["editor", true],
    ["viewer", false],
  ] as const)(
    "empty state for a %s on a shared dashboard: Add panel offered = %s",
    (role, offered) => {
      renderWithStore(<PanelList />, {
        auth: { status: "authenticated", currentUser: { id: "me" } as never },
        dashboards: {
          items: [
            {
              id: "dashboard-1",
              name: "Operations",
              meta: defaultMeta,
              appearance: defaultDashboardAppearance,
              layout: defaultDashboardLayout,
              accessRole: role,
              ownerId: role === "owner" ? "me" : "other",
            },
          ],
          selectedDashboardId: "dashboard-1",
        },
        panels: { items: [], loadedDashboardId: "dashboard-1", status: "succeeded" },
      });
      const emptyState = screen.getByLabelText("No panels yet");
      expect(within(emptyState).queryByRole("button", { name: "Add panel" }) !== null).toBe(
        offered,
      );
    },
  );

  it("renders the empty-state message when a selected dashboard has no panels", () => {
    renderWithStore(<PanelList />, {
      dashboards: {
        items: [
          {
            id: "dashboard-1",
            name: "Operations",
            meta: defaultMeta,
            appearance: defaultDashboardAppearance,
            layout: defaultDashboardLayout,
          },
        ],
        selectedDashboardId: "dashboard-1",
      },
      panels: {
        items: [],
        loadedDashboardId: "dashboard-1",
        status: "succeeded",
      },
    });

    const emptyState = screen.getByLabelText("No panels yet");
    expect(emptyState).toBeInTheDocument();
    expect(
      within(emptyState).getByText("Add a panel to start building your dashboard."),
    ).toBeInTheDocument();
    expect(within(emptyState).getByRole("button", { name: "Add panel" })).toBeInTheDocument();
  });

  it("renders panel content inside the dashboard grid foundation", () => {
    renderWithStore(<PanelList />, {
      dashboards: {
        items: [
          {
            id: "dashboard-1",
            name: "Operations",
            meta: defaultMeta,
            appearance: defaultDashboardAppearance,
            layout: defaultDashboardLayout,
          },
        ],
        selectedDashboardId: "dashboard-1",
      },
      panels: {
        items: [
          {
            id: "panel-1",
            dashboardId: "dashboard-1",
            title: "Revenue Pulse",
            type: "output" as const,
            meta: defaultMeta,
            appearance: defaultPanelAppearance,
          },
        ],
        loadedDashboardId: "dashboard-1",
        status: "succeeded",
      },
    });

    expect(screen.getByRole("heading", { name: "Revenue Pulse" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Move Revenue Pulse panel" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Revenue Pulse panel actions" })).toBeInTheDocument();
  });
});
