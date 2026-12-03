import { act } from "@testing-library/react";
import { createRef } from "react";
import { Responsive } from "react-grid-layout";
import { createScaledStrategy } from "react-grid-layout/core";
import { updatePanelTitle as updatePanelTitleRequest } from "../../services/panelService";
import { updatePanelsBatch as updatePanelsBatchRequest } from "../../services/panelService";
import { updateDashboardLayout as updateDashboardLayoutRequest } from "../../../dashboards/services/dashboardService";
import { AUTO_SAVE_INTERVAL_MS } from "../../hooks/usePanelUpdatesFlush";
import { accumulatePanelUpdate } from "../../state/panelsSlice";
import { renderWithStore } from "../../../../test/renderWithStore";
import { PanelGrid, type PanelGridHandle } from "./PanelGrid";
import { testPanel, DESKTOP_WIDTH, PHONE_WIDTH } from "../../test/PanelGridHelpers";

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

  // ─── HEL-301 hazard §4.1 — phone width is structurally incapable of persisting layout ──
  // Below panelGridConfig.breakpoints.sm (768px) PanelGrid mounts MobilePanelStack,
  // not DesktopPanelGrid — the only component that calls usePanelGridSave. These
  // tests are the structural regression guard for that guarantee: no
  // updateDashboardLayout dispatch (network PATCH) and no setLayoutPending
  // (hasPendingLayout) transition, on mount, on a width change that stays below
  // the boundary, or across the 30s auto-save tick.
  // HEL-1233: the one deliberate exception is the owner's one-time stored-layout repair POST
  // (`useStoredLayoutRepair`, mounted by PanelGrid at every width). It is not `updateDashboardLayout`
  // and never sets pending; these fixtures have no owner/stored-bad layout, so none fires here, and
  // `PanelGrid.storedLayoutRepair.test.tsx` pins that POST as the only write, owner-only,
  // stored-bad-only at phone width.
  describe("phone width — mobile stack (hazard §4.1)", () => {
    it("renders the read-only stack, not the RGL <Responsive> grid", () => {
      const { container } = renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={PHONE_WIDTH}
        />,
        { panels: { items: [testPanel] } },
      );

      expect(MockResponsive).not.toHaveBeenCalled();
      expect(container.querySelector(".mobile-panel-stack")).toBeInTheDocument();
    });

    it("dispatches no layout PATCH on mount, on a width change, or across the auto-save tick", () => {
      const { store, rerender } = renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={PHONE_WIDTH}
        />,
        { panels: { items: [testPanel] } },
      );

      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
      expect(store.getState().dashboards.hasPendingLayout).toBeFalsy();

      // Width change while still below the sm boundary (375 -> 400).
      rerender(
        <PanelGrid dashboardId="d1" layout={emptyLayout} panels={[testPanel]} width={400} />,
      );
      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
      expect(store.getState().dashboards.hasPendingLayout).toBeFalsy();

      // The 30s auto-save tick — DesktopPanelGrid's usePanelGridSave is
      // never mounted here, so there is no interval to fire in the first
      // place; advancing fake timers confirms nothing latent fires either.
      act(() => {
        jest.advanceTimersByTime(AUTO_SAVE_INTERVAL_MS + 1_000);
      });
      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
      expect(store.getState().dashboards.hasPendingLayout).toBeFalsy();
    });

    // HEL-304: rewrite of the former "does not register a save-flush handle"
    // test. The panel-update flush is now hoisted to PanelGrid and mounts at
    // every width, so the imperative handle IS live at phone width — it flushes
    // the pending panel batch — while still never dispatching a layout PATCH.
    it("exposes a live flush handle at phone width that flushes the panel batch but never PATCHes layout", async () => {
      const ref = createRef<PanelGridHandle>();
      const { store } = renderWithStore(
        <PanelGrid
          ref={ref}
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={PHONE_WIDTH}
        />,
        { panels: { items: [testPanel] } },
      );

      act(() => {
        store.dispatch(
          accumulatePanelUpdate({
            panelId: "panel-1",
            fields: { appearance: { background: "#123456", color: "inherit", transparency: 0 } },
          }),
        );
      });

      await act(async () => {
        ref.current?.flushAndReset();
      });

      expect(updatePanelsBatchMock).toHaveBeenCalledTimes(1);
      expect(store.getState().panels.pendingPanelUpdates).toEqual({});
      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
    });

    // Closes the coverage gap the `mobile-viewer-stack` spec's own scenario
    // wording calls out: a width change that crosses back *above* the sm
    // boundary while PanelGrid is already mounted must swap the mobile stack
    // out for the real RGL grid (and vice versa) — not get stuck on
    // whichever branch first mounted.
    it("swaps to the RGL <Responsive> grid when the width crosses back above 768px", () => {
      const { container, rerender } = renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={PHONE_WIDTH}
        />,
        { panels: { items: [testPanel] } },
      );

      expect(MockResponsive).not.toHaveBeenCalled();
      expect(container.querySelector(".mobile-panel-stack")).toBeInTheDocument();

      rerender(
        <PanelGrid dashboardId="d1" layout={emptyLayout} panels={[testPanel]} width={900} />,
      );

      expect(MockResponsive).toHaveBeenCalled();
      expect(container.querySelector(".mobile-panel-stack")).not.toBeInTheDocument();
      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
    });

    // HEL-304 Decision 3 / task 1.3 probe — a pure width change that crosses
    // below the sm boundary with no user drag must issue ZERO layout PATCH.
    // Layout persistence stays structurally desktop-only; the shell swap alone
    // never writes layout (the sacred HEL-301 xs byte-identity guarantee).
    it("issues zero layout PATCH on a pure resize across the 768px boundary (no drag)", async () => {
      const { rerender } = renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={DESKTOP_WIDTH}
        />,
        { panels: { items: [testPanel] } },
      );

      rerender(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={PHONE_WIDTH}
        />,
      );

      await act(async () => {
        jest.advanceTimersByTime(AUTO_SAVE_INTERVAL_MS + 1_000);
      });

      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
    });
  });
});
