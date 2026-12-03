import { fireEvent, screen } from "@testing-library/react";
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

  describe("zoom gesture (Ctrl+scroll and pinch)", () => {
    const gestureStore = {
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
        status: "succeeded" as const,
      },
    };

    it("Ctrl+scroll down (deltaY=100) decreases zoom by 0.1", () => {
      const { container } = renderWithStore(<PanelList />, gestureStore);
      const zoomContainer = container.querySelector(".panel-list__zoom-container")!;
      expect(screen.getByText("100%")).toBeInTheDocument();
      fireEvent.wheel(zoomContainer, { deltaY: 100, ctrlKey: true, deltaMode: 0 });
      expect(screen.getByText("90%")).toBeInTheDocument();
    });

    it("Ctrl+scroll up (deltaY=-100) increases zoom by 0.1", () => {
      const { container } = renderWithStore(<PanelList />, gestureStore);
      const zoomContainer = container.querySelector(".panel-list__zoom-container")!;
      fireEvent.wheel(zoomContainer, { deltaY: -100, ctrlKey: true, deltaMode: 0 });
      expect(screen.getByText("110%")).toBeInTheDocument();
    });

    it("plain scroll (no modifier key) does not change zoom level", () => {
      const { container } = renderWithStore(<PanelList />, gestureStore);
      const zoomContainer = container.querySelector(".panel-list__zoom-container")!;
      fireEvent.wheel(zoomContainer, { deltaY: 100, ctrlKey: false, deltaMode: 0 });
      expect(screen.getByText("100%")).toBeInTheDocument();
    });

    it("zoom is clamped at 0.5 minimum (Ctrl+scroll down at min)", () => {
      const { container } = renderWithStore(<PanelList />, {
        ...gestureStore,
        auth: {
          status: "authenticated" as const,
          currentUser: {
            id: "user-1",
            email: "test@example.com",
            displayName: "Test User",
            avatarUrl: null,
            tier: "free",
            createdAt: "2026-01-01T00:00:00Z",
            preferences: { accentColor: null, zoomLevels: { "dashboard-1": 0.5 } },
          },
        },
      });
      const zoomContainer = container.querySelector(".panel-list__zoom-container")!;
      expect(screen.getByText("50%")).toBeInTheDocument();
      fireEvent.wheel(zoomContainer, { deltaY: 100, ctrlKey: true, deltaMode: 0 });
      expect(screen.getByText("50%")).toBeInTheDocument();
    });

    it("zoom is clamped at 2.0 maximum (Ctrl+scroll up at max)", () => {
      const { container } = renderWithStore(<PanelList />, {
        ...gestureStore,
        auth: {
          status: "authenticated" as const,
          currentUser: {
            id: "user-1",
            email: "test@example.com",
            displayName: "Test User",
            avatarUrl: null,
            tier: "free",
            createdAt: "2026-01-01T00:00:00Z",
            preferences: { accentColor: null, zoomLevels: { "dashboard-1": 2.0 } },
          },
        },
      });
      const zoomContainer = container.querySelector(".panel-list__zoom-container")!;
      expect(screen.getByText("200%")).toBeInTheDocument();
      fireEvent.wheel(zoomContainer, { deltaY: -100, ctrlKey: true, deltaMode: 0 });
      expect(screen.getByText("200%")).toBeInTheDocument();
    });

    it("deltaMode=1 (line) wheel event is normalized correctly (deltaY=1 line to 24px effective)", () => {
      const { container } = renderWithStore(<PanelList />, gestureStore);
      const zoomContainer = container.querySelector(".panel-list__zoom-container")!;
      fireEvent.wheel(zoomContainer, { deltaY: 5, ctrlKey: true, deltaMode: 1 });
      expect(screen.getByText("90%")).toBeInTheDocument();
    });
  });

  it("passes updated zoomLevel to PanelGrid when zoom controls are used", () => {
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
      auth: {
        status: "authenticated",
        currentUser: {
          id: "user-1",
          email: "test@example.com",
          displayName: "Test User",
          avatarUrl: null,
          tier: "free",
          createdAt: "2026-01-01T00:00:00Z",
        },
      },
    });

    const initialCall = MockPanelGrid.mock.calls[MockPanelGrid.mock.calls.length - 1][0];
    expect(initialCall.zoomLevel).toBe(1.0);

    fireEvent.click(screen.getByRole("button", { name: "Zoom in" }));

    const afterZoomIn = MockPanelGrid.mock.calls[MockPanelGrid.mock.calls.length - 1][0];
    expect(afterZoomIn.zoomLevel).toBeCloseTo(1.1);

    fireEvent.click(screen.getByRole("button", { name: "Zoom out" }));
    fireEvent.click(screen.getByRole("button", { name: "Zoom out" }));

    const afterZoomOut = MockPanelGrid.mock.calls[MockPanelGrid.mock.calls.length - 1][0];
    expect(afterZoomOut.zoomLevel).toBeCloseTo(0.9);
  });
});
