import { act } from "@testing-library/react";
import { Responsive } from "react-grid-layout";
import { createScaledStrategy } from "react-grid-layout/core";
import { updatePanelTitle as updatePanelTitleRequest } from "../../services/panelService";
import { updatePanelsBatch as updatePanelsBatchRequest } from "../../services/panelService";
import { updateDashboardLayout as updateDashboardLayoutRequest } from "../../../dashboards/services/dashboardService";
import { AUTO_SAVE_INTERVAL_MS } from "../../hooks/usePanelUpdatesFlush";
import { accumulatePanelUpdate } from "../../state/panelsSlice";
import { SaveStateContext } from "../../../../context/SaveStateContext";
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

  // ─── HEL-304 — width-independent panel-update flush (remedy (a)) ──────────────
  // The pending-panel-updates flush lifecycle (30s interval, dashboard-switch
  // flush, Save-now registration, imperative handle) is hoisted out of
  // DesktopPanelGrid to PanelGrid, so it runs at EVERY container width. Panel
  // title/appearance edits staged below 768px (mobile stack) now persist via
  // the batch endpoint exactly like desktop; layout persistence stays
  // structurally desktop-only (zero layout PATCH from the phone path).
  describe("HEL-304 — width-independent panel-update flush", () => {
    const stagedAppearance = { background: "#123456", color: "inherit", transparency: 0 } as const;

    // 3.1 — appearance edit staged at phone width flushes on the auto-save tick.
    it("flushes an appearance edit staged at phone width on the auto-save tick", async () => {
      const { store } = renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={PHONE_WIDTH}
        />,
        { panels: { items: [testPanel] } },
      );

      act(() => {
        store.dispatch(
          accumulatePanelUpdate({ panelId: "panel-1", fields: { appearance: stagedAppearance } }),
        );
      });
      expect(updatePanelsBatchMock).not.toHaveBeenCalled();

      await act(async () => {
        jest.advanceTimersByTime(AUTO_SAVE_INTERVAL_MS + 1_000);
      });

      expect(updatePanelsBatchMock).toHaveBeenCalledTimes(1);
      expect(store.getState().panels.pendingPanelUpdates).toEqual({});
      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
    });

    // 3.2 — "Save now" at phone width dispatches the batch; no-op when clean.
    it("wires a functional Save-now at phone width and no-ops when clean", async () => {
      const holder: { fn: (() => void) | null } = { fn: null };
      const registerFlush = (fn: (() => void) | null) => {
        holder.fn = fn;
      };
      const { store } = renderWithStore(
        <SaveStateContext.Provider
          value={{
            registerFlush,
            flush: () => holder.fn?.(),
          }}
        >
          <PanelGrid
            dashboardId="d1"
            layout={emptyLayout}
            panels={[testPanel]}
            width={PHONE_WIDTH}
          />
        </SaveStateContext.Provider>,
        { panels: { items: [testPanel] } },
      );

      // A real flush handler is registered even at phone width.
      expect(holder.fn).not.toBeNull();

      act(() => {
        holder.fn?.();
      });
      expect(updatePanelsBatchMock).not.toHaveBeenCalled();

      act(() => {
        store.dispatch(
          accumulatePanelUpdate({ panelId: "panel-1", fields: { appearance: stagedAppearance } }),
        );
      });
      await act(async () => {
        holder.fn?.();
      });

      expect(updatePanelsBatchMock).toHaveBeenCalledTimes(1);
      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
    });

    // 3.3 — updates staged at desktop survive a width drop below 768px (the
    // resize-mid-edit strand) and flush on the next tick.
    it("does not strand updates staged at desktop when the width drops below 768px", async () => {
      const { store, rerender } = renderWithStore(
        <PanelGrid
          dashboardId="d1"
          layout={emptyLayout}
          panels={[testPanel]}
          width={DESKTOP_WIDTH}
        />,
        { panels: { items: [testPanel] } },
      );

      act(() => {
        store.dispatch(
          accumulatePanelUpdate({ panelId: "panel-1", fields: { appearance: stagedAppearance } }),
        );
      });

      // Window resized below the boundary before the next flush.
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

      expect(updatePanelsBatchMock).toHaveBeenCalledTimes(1);
      expect(store.getState().panels.pendingPanelUpdates).toEqual({});
      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
    });
  });
});
