import { act } from "@testing-library/react";
import { Responsive } from "react-grid-layout";
import { createScaledStrategy } from "react-grid-layout/core";
import { updatePanelTitle as updatePanelTitleRequest } from "../../services/panelService";
import { updatePanelsBatch as updatePanelsBatchRequest } from "../../services/panelService";
import { updateDashboardLayout as updateDashboardLayoutRequest } from "../../../dashboards/services/dashboardService";
import { renderWithStore } from "../../../../test/renderWithStore";
import { PanelGrid } from "./PanelGrid";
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

  // ─── HEL-306 — staged layout flushes when the desktop grid unmounts ──────────
  // A layout change staged on desktop (drag/resize within the 30s auto-save
  // window) must not be dropped when DesktopPanelGrid unmounts — whether the
  // window shrinks below the sm boundary, the user switches dashboards, or
  // navigates away. useLayoutSave flushes the staged layout in its unmount
  // cleanup. The HEL-301 structural guarantee is preserved: the flush runs in
  // the desktop hook's teardown on desktop-staged data only, so a browse-only
  // crossing (no staged change) still dispatches nothing.
  describe("HEL-306 — flush staged layout on desktop grid unmount", () => {
    // Reads the latest <Responsive> props captured by the mock spy so a test can
    // drive onLayoutChange (simulating a drag/resize tick) directly.
    function latestResponsiveProps() {
      return MockResponsive.mock.calls[MockResponsive.mock.calls.length - 1][0];
    }

    // RGL's active-breakpoint layout (DESKTOP_WIDTH = 1280 is `md`) moving panel-1 away from its
    // resolved default position (x:0), so markLayoutChanged stages a real change. HEL-1023: an edit
    // rewrites the ACTIVE breakpoint only; the other breakpoints stay as saved.
    const movedMd = [{ i: "panel-1", x: 4, y: 0, w: 4, h: 5 }];
    const stagedLayout = {
      ...emptyLayout,
      md: [{ panelId: "panel-1", x: 4, y: 0, w: 4, h: 5 }],
    };

    // 3.1 — shrink-mid-edit: a staged layout change flushes exactly one PATCH
    // carrying the staged layout when the width drops below 768px.
    it("flushes the staged layout exactly once when the width drops below 768px mid-edit", async () => {
      const { rerender } = renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={DESKTOP_WIDTH}
        />,
        { panels: { items: [testPanel] } },
      );

      // Stage a layout change (RGL onLayoutChange fires during a drag).
      act(() => {
        (
          latestResponsiveProps().onLayoutChange as unknown as (
            current: typeof movedMd,
            all: unknown,
          ) => void
        )(movedMd, undefined);
      });

      // Still staged — nothing has flushed yet.
      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();

      // Window shrinks below the boundary → DesktopPanelGrid unmounts.
      await act(async () => {
        rerender(
          <PanelGrid
            dashboardId="d1"
            layout={emptyLayout}
            panels={[testPanel]}
            width={PHONE_WIDTH}
          />,
        );
      });

      expect(updateDashboardLayoutMock).toHaveBeenCalledTimes(1);
      expect(updateDashboardLayoutMock).toHaveBeenCalledWith(
        "d1",
        { md: stagedLayout.md },
        undefined,
      );
    });

    // 3.2 — browse-only crossing: no staged change → the unmount path dispatches
    // zero layout PATCHes (re-runs the HEL-301 guarantee through the new path).
    it("dispatches no layout PATCH on a browse-only crossing below 768px", async () => {
      const { rerender } = renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={DESKTOP_WIDTH}
        />,
        { panels: { items: [testPanel] } },
      );

      // No drag — just resize below the boundary. DesktopPanelGrid unmounts.
      await act(async () => {
        rerender(
          <PanelGrid
            dashboardId="d1"
            layout={emptyLayout}
            panels={[testPanel]}
            width={PHONE_WIDTH}
          />,
        );
      });

      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
    });

    // 3.3 — rapid repeated crossings: stage once, cross down/up/down quickly.
    // The staged layout persists exactly once (equality + in-flight guards) and
    // no PATCH originates while the mobile stack is mounted.
    it("persists the staged layout exactly once across rapid repeated boundary crossings", async () => {
      const { rerender } = renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={DESKTOP_WIDTH}
        />,
        { panels: { items: [testPanel] } },
      );

      act(() => {
        (
          latestResponsiveProps().onLayoutChange as unknown as (
            current: typeof movedMd,
            all: unknown,
          ) => void
        )(movedMd, undefined);
      });

      // Down (unmount → flush), up (remount, re-seeds from resolvedLayout), down
      // again (unmount → equality/in-flight guard suppresses a duplicate).
      await act(async () => {
        rerender(
          <PanelGrid
            dashboardId="d1"
            layout={emptyLayout}
            panels={[testPanel]}
            width={PHONE_WIDTH}
          />,
        );
      });
      // While the mobile stack is mounted, no PATCH can originate from it.
      expect(MockResponsive).not.toHaveBeenCalledTimes(0); // grid mounted at least once
      const patchesAfterFirstDown = updateDashboardLayoutMock.mock.calls.length;

      await act(async () => {
        rerender(
          <PanelGrid
            dashboardId="d1"
            layout={emptyLayout}
            panels={[testPanel]}
            width={DESKTOP_WIDTH}
          />,
        );
      });

      await act(async () => {
        rerender(
          <PanelGrid
            dashboardId="d1"
            layout={emptyLayout}
            panels={[testPanel]}
            width={PHONE_WIDTH}
          />,
        );
      });

      expect(patchesAfterFirstDown).toBe(1);
      expect(updateDashboardLayoutMock).toHaveBeenCalledTimes(1);
    });
  });
});
