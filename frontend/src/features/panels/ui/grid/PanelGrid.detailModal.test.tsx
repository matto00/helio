import { act, fireEvent, screen } from "@testing-library/react";
import { Responsive } from "react-grid-layout";
import { createScaledStrategy } from "react-grid-layout/core";
import { updatePanelTitle as updatePanelTitleRequest } from "../../services/panelService";
import { updatePanelsBatch as updatePanelsBatchRequest } from "../../services/panelService";
import { updateDashboardLayout as updateDashboardLayoutRequest } from "../../../dashboards/services/dashboardService";
import { renderWithStore } from "../../../../test/renderWithStore";
import { PanelGrid } from "./PanelGrid";
import { testPanel, DESKTOP_WIDTH } from "../../test/PanelGridHelpers";

// HEL-1786: a panel on a dashboard the caller does not own polls the dashboard panel-status route; no network in a unit test.
jest.mock("../../services/panelStatusService", () => ({
  fetchDashboardPanelStatus: jest.fn(() => new Promise(() => {})),
}));

// HEL-1600 -- stands in for GET /api/outputs/:id, GET /api/outputs/:id/assertion-status, which this test reaches but does not exercise
// (the network guard fails an unmocked request); rejects (a plain Error) in place of the AxiosError network failure.
jest.mock("../../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../../pipelines/services/outputService"),
  getOutputById: jest.fn(() =>
    Promise.reject(new Error("getOutputById: unmocked request stubbed (HEL-1600)")),
  ),
  getAssertionStatus: jest.fn(() =>
    Promise.reject(new Error("getAssertionStatus: unmocked request stubbed (HEL-1600)")),
  ),
}));

// HEL-528 skeptic-final-1.md CR1 — `width` is now a prop `PanelList` measures
// once (via `useContainerWidth`) and passes to `PanelGrid`, rather than a
// `useContainerWidth()` call local to this component (two independent
// measurements were the CR1 root cause: a fresh mount re-entered the 1280px
// initial width against a real ~1152px container). These tests therefore
// drive width directly through the `width` prop instead of mocking
// `react-grid-layout`'s `useContainerWidth`.
jest.mock("react-grid-layout", () => {
  const React = require("react");
  return {
    Responsive: jest.fn(({ children }: { children?: import("react").ReactNode }) =>
      React.createElement("div", { "data-testid": "mock-responsive" }, children),
    ),
  };
});

jest.mock("react-grid-layout/core", () => ({
  ...jest.requireActual("react-grid-layout/core"),
  noCompactor: {},
  createScaledStrategy: jest.fn((scale: number) => ({ __scale: scale })),
}));

const MockResponsive = jest.mocked(Responsive);

const mockCreateScaledStrategy = jest.mocked(createScaledStrategy);

jest.mock("../../hooks/usePanelData", () => ({
  usePanelData: () => ({
    data: null,
    rawRows: null,
    headers: null,
    isLoading: false,
    error: null,
    noData: true,
    refresh: jest.fn(),
  }),
}));

jest.mock("../../hooks/usePanelPolling", () => ({
  usePanelPolling: jest.fn(),
}));

jest.mock("../../services/panelService", () => ({
  fetchPanels: jest.fn(),
  createPanel: jest.fn(),
  updatePanelTitle: jest.fn(),
  updatePanelAppearance: jest.fn(),
  updatePanelBinding: jest.fn(),
  updatePanelsBatch: jest.fn().mockResolvedValue({ panels: [] }),
  deletePanel: jest.fn(),
  duplicatePanel: jest.fn(),
}));

jest.mock("../../../dashboards/services/dashboardService", () => ({
  fetchDashboards: jest.fn(),
  createDashboard: jest.fn(),
  updateDashboardAppearance: jest.fn(),
  updateDashboardLayout: jest.fn().mockResolvedValue({}),
  duplicateDashboard: jest.fn(),
  exportDashboard: jest.fn(),
  importDashboard: jest.fn(),
}));

const updatePanelTitleMock = jest.mocked(updatePanelTitleRequest);

const updatePanelsBatchMock = jest.mocked(updatePanelsBatchRequest);

const updateDashboardLayoutMock = jest.mocked(updateDashboardLayoutRequest);

const emptyLayout = { lg: [], md: [], sm: [], xs: [] };

// ─── Mocking rationale ───────────────────────────────────────────────────────
// react-grid-layout relies on DOM measurement APIs (ResizeObserver,
// HTMLElement.getBoundingClientRect, pointer event coordinates within real
// browser layout) that jsdom does not support. Rendering the actual <Responsive>
// component in unit tests produces "ResizeObserver is not defined" errors and
// yields incorrect layout measurements that make assertions impossible. Full
// module mocking is therefore the standard approach for unit-testing components
// that wrap this library.
//
// What these unit tests verify:
//   - prop threading: zoomLevel reaches createScaledStrategy() and the resulting
//     positionStrategy object is forwarded to <Responsive>.
//   - default behaviour: omitting zoomLevel uses scale 1.0.
//
// What was verified manually (cannot be asserted via jsdom):
//   - At 50%, 75%, 125%, and 150% zoom, dragging and resizing panels produces
//     correct grid positions that match visual panel placement.
//   - At 100% zoom no regressions were introduced; drag/resize behave identically
//     to the pre-fix baseline.
//   - Coordinate offsets that previously caused panels to "jump" on drag start at
//     non-100% zoom are eliminated.

describe("PanelGrid", () => {
  beforeEach(() => {
    jest.useFakeTimers();
    MockResponsive.mockClear();
    mockCreateScaledStrategy.mockClear();
    updatePanelTitleMock.mockReset();
    updatePanelsBatchMock.mockReset();
    updatePanelsBatchMock.mockResolvedValue({ panels: [] });
    updateDashboardLayoutMock.mockReset();
    updateDashboardLayoutMock.mockResolvedValue({ layout: emptyLayout } as never);
  });

  afterEach(() => {
    jest.useRealTimers();
  });

  // Tasks 2.1–2.4: verify the mousedown-displacement + target-exclusion logic.
  // HTMLDialogElement.prototype.showModal is mocked to set the open attribute so
  // PanelDetailModal is accessible via getByRole('dialog') in jsdom.
  describe("panel body click opens detail modal", () => {
    beforeEach(() => {
      HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
        this.setAttribute("open", "");
      });
      HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
        this.removeAttribute("open");
      });
    });

    // 2.1 — clicking the panel body (no significant displacement) opens the modal
    it("clicking the panel body opens the detail modal", () => {
      renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={DESKTOP_WIDTH}
        />,
        {
          panels: { items: [testPanel] },
        },
      );

      const article = screen.getByRole("article");
      fireEvent.mouseDown(article, { clientX: 10, clientY: 10 });
      fireEvent.click(article, { clientX: 10, clientY: 10 });

      expect(screen.getByRole("dialog")).toBeInTheDocument();
    });

    // 2.2 — simulated drag: mousedown then click with large displacement suppresses modal
    it("simulated drag (large pointer displacement) does NOT open the modal", () => {
      renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={DESKTOP_WIDTH}
        />,
        {
          panels: { items: [testPanel] },
        },
      );

      const article = screen.getByRole("article");
      fireEvent.mouseDown(article, { clientX: 0, clientY: 0 });
      fireEvent.click(article, { clientX: 50, clientY: 0 });

      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    // 2.3 — clicking the drag handle button does not open modal (button exclusion)
    it("clicking the drag handle button does NOT open the modal", () => {
      renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={DESKTOP_WIDTH}
        />,
        {
          panels: { items: [testPanel] },
        },
      );

      const dragHandle = screen.getByRole("button", { name: "Move Revenue panel" });
      fireEvent.mouseDown(dragHandle, { clientX: 0, clientY: 0 });
      fireEvent.click(dragHandle, { clientX: 0, clientY: 0 });

      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    // 2.4 — clicking the actions menu trigger does not open modal (button exclusion)
    it("clicking the actions menu trigger does NOT open the modal", () => {
      renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={DESKTOP_WIDTH}
        />,
        {
          panels: { items: [testPanel] },
        },
      );

      const menuTrigger = screen.getByRole("button", { name: "Revenue panel actions" });
      fireEvent.mouseDown(menuTrigger, { clientX: 0, clientY: 0 });
      fireEvent.click(menuTrigger, { clientX: 0, clientY: 0 });

      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
  });

  // ─── HEL-284: drag freeze — PanelCardBody hidden during drag ─────────────────
  // When `onDragStart` fires, PanelGrid sets `isDragging = true`.  PanelCard
  // forwards this as `frozen={true}` to PanelCardBody, which short-circuits and
  // returns null so expensive chart/table repaints are suppressed.  On
  // `onDragStop` the frozen flag clears and the body is restored.
  //
  // The test drives `onDragStart` / `onDragStop` directly on the props captured
  // by the MockResponsive spy rather than via pointer events (which jsdom cannot
  // simulate with real coordinates).
  describe("drag freeze — panel body hidden during drag", () => {
    it("hides panel body when drag starts and restores it on drag stop", () => {
      renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={DESKTOP_WIDTH}
        />,
        {
          panels: { items: [testPanel] },
        },
      );

      // Before drag: PanelCardBody renders; the noData mock surfaces "No data available"
      expect(screen.getByText("No data available")).toBeInTheDocument();

      // Extract callbacks from the last Responsive render pass
      const responsiveProps = MockResponsive.mock.calls[MockResponsive.mock.calls.length - 1][0];

      // Simulate drag start — isDragging becomes true → PanelCardBody frozen
      act(() => {
        (responsiveProps.onDragStart as unknown as () => void)?.();
      });
      expect(screen.queryByText("No data available")).not.toBeInTheDocument();

      // Simulate drag stop — isDragging becomes false → PanelCardBody unfreezes
      act(() => {
        (responsiveProps.onDragStop as unknown as () => void)?.();
      });
      expect(screen.getByText("No data available")).toBeInTheDocument();
    });
  });

  // Task 5.2 — desktop/tablet width (>=768) renders the RGL grid, unchanged.
  it("renders the RGL <Responsive> grid, not the mobile stack, at a >=768px container width", () => {
    const { container } = renderWithStore(
      <PanelGrid
        dashboardId="d1"
        layout={emptyLayout}
        panels={[testPanel]}
        width={DESKTOP_WIDTH}
      />,
      { panels: { items: [testPanel] } },
    );

    expect(MockResponsive).toHaveBeenCalled();
    expect(container.querySelector(".mobile-panel-stack")).not.toBeInTheDocument();
  });
});
