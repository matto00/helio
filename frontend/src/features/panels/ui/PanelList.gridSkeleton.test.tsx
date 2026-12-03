import { act, screen, within } from "@testing-library/react";
import {
  createPanel as createPanelRequest,
  fetchPanels as fetchPanelsRequest,
} from "../services/panelService";
import { createDashboard as createDashboardRequest } from "../../dashboards/services/dashboardService";
import { fetchPanels as fetchPanelsThunk } from "../state/panelsSlice";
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

/** Base dashboard store slice used by most tests. */
const baseDashboardsState = {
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
};

describe("PanelList", () => {
  beforeEach(() => {
    MockPanelGrid.mockClear();
    createPanelMock.mockReset();
    fetchPanelsMock.mockReset();
    createDashboardMock.mockReset();
  });

  // ── HEL-528 — grid skeleton (design.md D10/D11/D12) ────────────────────────
  describe("grid skeleton (HEL-528)", () => {
    it("renders skeleton placeholders inside the zoom container while the selected dashboard's panels are loading", () => {
      const { container } = renderWithStore(<PanelList />, {
        dashboards: baseDashboardsState,
        panels: { items: [], loadedDashboardId: null, status: "loading" },
      });

      expect(container.querySelector('[aria-label="Loading panels"]')).toBeInTheDocument();
      expect(
        container.querySelector(".panel-list__zoom-container .ui-skeleton"),
      ).toBeInTheDocument();
      expect(screen.queryByText("No panels yet")).not.toBeInTheDocument();
    });

    // HEL-1575 task 4.5(6) -- a lazy warm restore reads the browser store for up to 500 ms while `status`
    // is still "succeeded" with the PREVIOUS dashboard's items; that frame must show the skeleton.
    it("shows the skeleton (not a blank frame, not the old dashboard's grid) while a lazy warm restore is reading", () => {
      const { container } = renderWithStore(<PanelList />, {
        dashboards: baseDashboardsState,
        panels: {
          items: [{ id: "old", dashboardId: "dashboard-2", title: "Old" }],
          loadedDashboardId: "dashboard-2",
          status: "succeeded",
          restoringDashboardId: "dashboard-1",
        },
      });

      expect(container.querySelector('[aria-label="Loading panels"]')).toBeInTheDocument();
      expect(screen.queryByText("Old")).not.toBeInTheDocument();
    });

    it("without the restoring flag the same state renders neither grid nor skeleton (the blank frame this fixes)", () => {
      const { container } = renderWithStore(<PanelList />, {
        dashboards: baseDashboardsState,
        panels: {
          items: [{ id: "old", dashboardId: "dashboard-2", title: "Old" }],
          loadedDashboardId: "dashboard-2",
          status: "succeeded",
        },
      });

      expect(container.querySelector('[aria-label="Loading panels"]')).not.toBeInTheDocument();
      expect(screen.queryByText("Old")).not.toBeInTheDocument();
    });

    // The two panel-count-pill guards that lived here (6.8a and the CR3
    // bootstrap window) are gone with the pill itself: the header bar that
    // held it was removed, so "0 panels" can no longer be shown prematurely
    // because it is never shown at all. The grid-skeleton assertions those
    // tests sat beside are untouched.

    // HEL-548 D2a — HEL-528 task 6.5c-ii assigned closing this gap to
    // HEL-548 by name. INVERTED, not deleted: the sibling "no skeleton"
    // assertion is kept unchanged (D2 must not regress it) — only the
    // "No panels yet" assertion flips, from "must not render" to "must
    // render", because this ticket's own headline criterion ("no section
    // renders blank") requires the terminal post-delete state to show the
    // empty state instead of nothing at all.
    it("D11 mirror-image, INVERTED (HEL-548 D2a) — status idle with a dashboard selected, staleDashboardId matching it (post-delete terminal state) renders the empty state, still no skeleton", () => {
      const { container } = renderWithStore(<PanelList />, {
        dashboards: baseDashboardsState,
        // markDashboardPanelsStale's terminal state: status back to "idle",
        // loadedDashboardId cleared, items emptied, staleDashboardId recorded
        // as the invalidated dashboard, nothing scheduled to refetch
        // (panelsSlice.ts's markDashboardPanelsStale reducer).
        panels: {
          items: [],
          loadedDashboardId: null,
          status: "idle",
          staleDashboardId: "dashboard-1",
        },
      });

      expect(container.querySelector(".ui-skeleton")).not.toBeInTheDocument();
      // HEL-528 design.md D11 traced this §7 gap and named HEL-548 as its
      // owner; HEL-548 D1/D2 closes it via the staleDashboardId
      // discriminator.
      const emptyState = screen.getByLabelText("No panels yet");
      expect(emptyState).toBeInTheDocument();
      expect(within(emptyState).getByRole("button", { name: "Add panel" })).toBeInTheDocument();
    });

    // HEL-548 task 2.5 — the OTHER half of the same `idle` state: no
    // staleDashboardId recorded for this dashboard, so a fetch is provably
    // about to be dispatched (App.tsx's mount/selection effect) — the
    // skeleton must render, not the empty state, or a page load would flash
    // "No panels yet" for one frame before the real panels arrive.
    it("pre-dispatch idle frame (HEL-548 D2) — status idle, staleDashboardId NOT matching the selected dashboard, renders the skeleton, not the empty state", () => {
      const { container } = renderWithStore(<PanelList />, {
        dashboards: baseDashboardsState,
        panels: { items: [], loadedDashboardId: null, status: "idle", staleDashboardId: null },
      });

      expect(
        container.querySelector(".panel-list__zoom-container .ui-skeleton"),
      ).toBeInTheDocument();
      expect(screen.queryByText("No panels yet")).not.toBeInTheDocument();
    });

    it("D12 — selecting a different dashboard renders the skeleton instead of the previous dashboard's panels", () => {
      const { container } = renderWithStore(<PanelList />, {
        dashboards: {
          items: [
            ...baseDashboardsState.items,
            {
              id: "dashboard-2",
              name: "Executive",
              meta: defaultMeta,
              appearance: defaultDashboardAppearance,
              layout: defaultDashboardLayout,
            },
          ],
          // The newly-selected dashboard...
          selectedDashboardId: "dashboard-2",
        },
        panels: {
          // ...but `items` still holds the PREVIOUS dashboard's panels —
          // `fetchPanels.pending` does not clear them.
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
          status: "loading",
        },
      });

      expect(container.querySelector(".ui-skeleton")).toBeInTheDocument();
      expect(screen.queryByRole("heading", { name: "Revenue Pulse" })).not.toBeInTheDocument();
    });

    it("a refetch of the SAME dashboard keeps rendering its panels instead of the skeleton", () => {
      const { container } = renderWithStore(<PanelList />, {
        dashboards: baseDashboardsState,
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
          status: "loading",
        },
      });

      expect(container.querySelector(".ui-skeleton")).not.toBeInTheDocument();
      expect(screen.getByRole("heading", { name: "Revenue Pulse" })).toBeInTheDocument();
    });
  });

  // ── HEL-1584 D5 — the skeleton grid crossfades into the real grid, inside the always-mounted zoom container ──
  describe("grid crossfade (HEL-1584)", () => {
    const loadedPanel = {
      id: "panel-1",
      dashboardId: "dashboard-1",
      title: "Revenue Pulse",
      type: "output" as const,
      meta: defaultMeta,
      appearance: defaultPanelAppearance,
    };

    it("when the panels arrive the skeleton leaves in place (hidden from assistive technology) and the grid gets no layer fade", () => {
      const { container, store } = renderWithStore(<PanelList />, {
        dashboards: baseDashboardsState,
        panels: { items: [], loadedDashboardId: null, status: "loading" },
      });
      const zoomContainer = container.querySelector(".panel-list__zoom-container");
      const skeletonLayer = () => container.querySelector(".crossfade__skeleton");
      expect(skeletonLayer()).not.toHaveAttribute("aria-hidden");

      act(() => {
        store.dispatch(fetchPanelsThunk.fulfilled([loadedPanel as never], "req", "dashboard-1"));
      });

      expect(screen.getByRole("heading", { name: "Revenue Pulse" })).toBeInTheDocument();
      expect(skeletonLayer()).toHaveAttribute("aria-hidden", "true");
      expect(skeletonLayer()).toHaveAttribute("inert");
      expect(skeletonLayer()).toHaveClass("crossfade__skeleton--leaving");
      // The cards bring their own entrance: no layer fade on top of it.
      expect(container.querySelector(".crossfade__content--entering")).toBeNull();
      // Block layers, so the grid root keeps the zoom container's full width.
      expect(container.querySelector(".crossfade")).toHaveClass("crossfade--block");
      // The single always-mounted wrapper is the same node before and after (the width observer's target).
      expect(container.querySelector(".panel-list__zoom-container")).toBe(zoomContainer);
      expect(zoomContainer?.querySelectorAll(".panel-list__zoom-container")).toHaveLength(0);
    });

    it("renders the grid alone, with no skeleton layer, when the panels were already loaded", () => {
      const { container } = renderWithStore(<PanelList />, {
        dashboards: baseDashboardsState,
        panels: {
          items: [loadedPanel as never],
          loadedDashboardId: "dashboard-1",
          status: "succeeded",
        },
      });
      expect(container.querySelector(".crossfade__skeleton")).toBeNull();
      expect(screen.getByRole("heading", { name: "Revenue Pulse" })).toBeInTheDocument();
    });
  });
});
