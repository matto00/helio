// POC story panels: in view mode the grid is fed a DERIVED layout (one composite item in place of its members). This
// pins that RGL's echo of that layout (it calls onLayoutChange on mount and on every breakpoint change with exactly the
// layout it was fed) never stages, records or PATCHes anything, and that edit mode gets the real layout back.
import { act } from "@testing-library/react";
import { Responsive } from "react-grid-layout";

import { updateDashboardLayout as updateDashboardLayoutRequest } from "../../../../dashboards/services/dashboardService";
import { setEditingLayoutDashboardId } from "../../../../layout/state/layoutHistorySlice";
import { applyLayoutUndo } from "../../../../layout/state/layoutHistoryThunks";
import { useAppSelector } from "../../../../../hooks/reduxHooks";
import { makeOutputPanel } from "../../../../../test/panelFixtures";
import { renderWithStore } from "../../../../../test/renderWithStore";
import { AUTO_SAVE_INTERVAL_MS } from "../../../hooks/usePanelUpdatesFlush";
import { PanelGrid } from "../PanelGrid";

jest.mock("../../../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../../../pipelines/services/outputService"),
  getOutputById: jest.fn(() => Promise.reject(new Error("getOutputById: unmocked (story POC)"))),
  getAssertionStatus: jest.fn(() =>
    Promise.reject(new Error("getAssertionStatus: unmocked (story POC)")),
  ),
}));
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
jest.mock("../../../hooks/usePanelData", () => ({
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
jest.mock("../../../hooks/usePanelPolling", () => ({ usePanelPolling: jest.fn() }));
jest.mock("../../../services/panelService", () => ({
  fetchPanels: jest.fn(),
  createPanel: jest.fn(),
  updatePanelsBatch: jest.fn().mockResolvedValue({ panels: [] }),
}));
jest.mock("../../../../dashboards/services/dashboardService", () => ({
  fetchDashboards: jest.fn(),
  updateDashboardLayout: jest.fn(),
}));

const MockResponsive = jest.mocked(Responsive);
const updateDashboardLayoutMock = jest.mocked(updateDashboardLayoutRequest);

const LG_WIDTH = 1700;
const panels = [
  makeOutputPanel({ id: "a", dashboardId: "d1", title: "Rate cut ahead" }),
  makeOutputPanel({ id: "b", dashboardId: "d1", title: " rate CUT  ahead" }),
  makeOutputPanel({ id: "c", dashboardId: "d1", title: "Other" }),
];
const items = [
  { panelId: "a", x: 0, y: 0, w: 6, h: 5 },
  { panelId: "b", x: 6, y: 0, w: 6, h: 5 },
  { panelId: "c", x: 0, y: 5, w: 6, h: 4 },
];
const storeLayout = { lg: items, md: items, sm: items, xs: items };

type RglItem = { i: string; x: number; y: number; w: number; h: number; static?: boolean };
type Props = {
  onDragStart: () => void;
  onDragStop: () => void;
  onResizeStart: () => void;
  onResizeStop: () => void;
  onLayoutChange: (current: RglItem[] | undefined, all: unknown) => void;
  layouts: Record<string, RglItem[]>;
};
const props = () =>
  MockResponsive.mock.calls[MockResponsive.mock.calls.length - 1][0] as unknown as Props;
const fed = (bp: string) => props().layouts[bp].map(({ i, x, y, w, h }) => ({ i, x, y, w, h }));

function Connected({ width }: { width: number }) {
  const layout = useAppSelector((s) => s.dashboards.items[0].layout);
  return <PanelGrid dashboardId="d1" layout={layout} panels={panels} width={width} />;
}

function setup() {
  const ctx = renderWithStore(<Connected width={LG_WIDTH} />, {
    dashboards: { items: [{ id: "d1", name: "D", layout: storeLayout }] },
    panels: { items: panels },
  });
  const flush = async () => {
    await act(async () => {
      jest.advanceTimersByTime(AUTO_SAVE_INTERVAL_MS + 100);
    });
  };
  return { ...ctx, flush, storeLayoutNow: () => ctx.store.getState().dashboards.items[0].layout };
}

describe("DesktopPanelGrid story panels (POC)", () => {
  beforeEach(() => {
    jest.useFakeTimers();
    window.localStorage.setItem("helio.storyPanels", "on");
    MockResponsive.mockClear();
    updateDashboardLayoutMock.mockReset();
    updateDashboardLayoutMock.mockImplementation(
      async (_id, layout) => ({ layout: { ...storeLayout, ...layout } }) as never,
    );
  });
  afterEach(() => {
    window.localStorage.removeItem("helio.storyPanels");
    jest.useRealTimers();
  });

  it("feeds RGL one static composite over the members' bounding box in view mode", () => {
    setup();
    const lg = props().layouts.lg;
    expect(lg.map((item) => item.i).sort()).toEqual(["c", "story:a"]);
    expect(lg.find((item) => item.i === "story:a")).toMatchObject({
      x: 0,
      y: 0,
      w: 12,
      h: 5,
      static: true,
    });
    expect(document.querySelectorAll(".story-card")).toHaveLength(1);
  });

  it("RGL echoing the derived layout stages nothing, records no history and never PATCHes", async () => {
    const { store, flush, storeLayoutNow } = setup();
    const before = storeLayoutNow();
    act(() => props().onLayoutChange(fed("lg"), undefined));
    await flush();
    expect(store.getState().dashboards.hasPendingLayout).toBeFalsy();
    expect(store.getState().layoutHistory.byDashboard.d1?.past ?? []).toEqual([]);
    expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
    expect(storeLayoutNow()).toBe(before);
  });

  it("a measured story gets an exact FRACTIONAL height, and RGL echoing it still stages and PATCHes nothing", async () => {
    // The composite's content measures 175px: its derived h is (175 + gap) / (rowHeight + gap), not whole rows.
    const rect = jest
      .spyOn(HTMLElement.prototype, "getBoundingClientRect")
      .mockImplementation(function (this: HTMLElement) {
        const height = this.classList.contains("story-card__content") ? 175 : 0;
        return {
          height,
          width: 0,
          top: 0,
          left: 0,
          right: 0,
          bottom: height,
          x: 0,
          y: 0,
        } as DOMRect;
      });
    try {
      const { store, flush, storeLayoutNow } = setup();
      const story = props().layouts.lg.find((item) => item.i === "story:a") as RglItem;
      expect(story.h).not.toBe(Math.round(story.h));
      expect(story.h).toBeLessThan(5);
      const c = props().layouts.lg.find((item) => item.i === "c") as RglItem;
      expect(c.y).toBe(story.h); // pulled up to exactly under the story
      const before = storeLayoutNow();
      act(() => props().onLayoutChange(fed("lg"), undefined));
      await flush();
      expect(store.getState().dashboards.hasPendingLayout).toBeFalsy();
      expect(store.getState().layoutHistory.byDashboard.d1?.past ?? []).toEqual([]);
      expect(updateDashboardLayoutMock).not.toHaveBeenCalled();
      expect(storeLayoutNow()).toBe(before);
      const stored = Object.values(storeLayoutNow()).flat() as Array<{ y: number; h: number }>;
      expect(stored.every((item) => Number.isInteger(item.y) && Number.isInteger(item.h))).toBe(
        true,
      );
    } finally {
      rect.mockRestore();
    }
  });

  describe("layout edit mode: a story is one block", () => {
    const editSetup = () => {
      const ctx = setup();
      act(() => void ctx.store.dispatch(setEditingLayoutDashboardId("d1")));
      const drag = (reported: RglItem[]) => {
        act(() => props().onDragStart());
        act(() => {
          props().onDragStop();
          props().onLayoutChange(reported, undefined);
        });
      };
      const undo = () => act(() => void ctx.store.dispatch(applyLayoutUndo("d1") as never));
      return { ...ctx, drag, undo };
    };
    // RGL's report after the story block is dropped 4 rows lower (below "c").
    const droppedBelowC = [
      { i: "c", x: 0, y: 5, w: 6, h: 4 },
      { i: "story:a", x: 0, y: 9, w: 12, h: 5 },
    ];

    it("feeds RGL one movable whole-row item over the members' box and renders one story card", () => {
      editSetup();
      const lg = props().layouts.lg;
      expect(lg.map((item) => item.i).sort()).toEqual(["c", "story:a"]);
      const block = lg.find((item) => item.i === "story:a") as RglItem;
      expect(block).toMatchObject({ x: 0, y: 0, w: 12, h: 5 });
      expect(block.static).toBeFalsy();
      // CR 3: an automatic group is movable but never resizable in edit mode.
      expect((block as RglItem & { isResizable?: boolean }).isResizable).toBe(false);
      expect(document.querySelectorAll(".story-card[data-editing]")).toHaveLength(1);
      expect(
        document.querySelector('.story-card [aria-label="Move Rate cut ahead story"]'),
      ).not.toBeNull();
    });

    it("one group drag writes moved integer positions for every member and nothing for other panels", async () => {
      const { drag, flush, storeLayoutNow } = editSetup();
      drag(droppedBelowC);
      expect(storeLayoutNow().lg).toEqual([
        { panelId: "a", x: 0, y: 9, w: 6, h: 5 },
        { panelId: "b", x: 6, y: 9, w: 6, h: 5 },
        { panelId: "c", x: 0, y: 5, w: 6, h: 4 },
      ]);
      // Other breakpoints are untouched: RGL edits the current one only.
      expect(storeLayoutNow().md).toBe(storeLayout.md);
      await flush();
      expect(updateDashboardLayoutMock).toHaveBeenCalledTimes(1);
      expect(updateDashboardLayoutMock).toHaveBeenCalledWith(
        "d1",
        { lg: storeLayoutNow().lg },
        undefined,
      );
      // The story re-forms at its new place.
      expect(props().layouts.lg.find((item) => item.i === "story:a")).toMatchObject({ y: 9 });
    });

    it("one undo step reverts the whole group move", () => {
      const { drag, undo, store, storeLayoutNow } = editSetup();
      drag(droppedBelowC);
      expect(store.getState().layoutHistory.byDashboard.d1.past).toHaveLength(1);
      undo();
      expect(storeLayoutNow().lg).toEqual(items);
    });

    it("no story id ever reaches the stored layout, the save PATCH or the repair input", async () => {
      const { drag, flush, storeLayoutNow } = editSetup();
      // The mount echo, a drag, and a resize of the block.
      act(() => props().onLayoutChange(fed("lg"), undefined));
      drag(droppedBelowC);
      act(() => props().onResizeStart());
      act(() => {
        props().onResizeStop();
        props().onLayoutChange(
          [
            { i: "c", x: 0, y: 5, w: 6, h: 4 },
            { i: "story:a", x: 0, y: 9, w: 12, h: 8 },
          ],
          undefined,
        );
      });
      await flush();
      // `useStoredLayoutRepair` posts a patch built from this same stored layout.
      expect(JSON.stringify(storeLayoutNow())).not.toContain("story:");
      expect(JSON.stringify(updateDashboardLayoutMock.mock.calls)).not.toContain("story:");
      expect(storeLayoutNow().lg.find((item: { panelId: string }) => item.panelId === "a")).toEqual(
        {
          panelId: "a",
          x: 0,
          y: 9,
          w: 6,
          h: 8,
        },
      );
    });

    it("flag off leaves edit mode unchanged: real items, and a drag writes only what RGL reported", () => {
      window.localStorage.setItem("helio.storyPanels", "off");
      const { drag, storeLayoutNow } = editSetup();
      expect(
        props()
          .layouts.lg.map((item) => item.i)
          .sort(),
      ).toEqual(["a", "b", "c"]);
      expect(document.querySelectorAll(".story-card")).toHaveLength(0);
      drag([
        { i: "a", x: 0, y: 9, w: 6, h: 5 },
        { i: "b", x: 6, y: 0, w: 6, h: 5 },
        { i: "c", x: 0, y: 5, w: 6, h: 4 },
      ]);
      expect(
        storeLayoutNow().lg.find((item: { panelId: string }) => item.panelId === "b"),
      ).toMatchObject({ y: 0 });
      expect(
        storeLayoutNow().lg.find((item: { panelId: string }) => item.panelId === "a"),
      ).toMatchObject({ y: 9 });
    });
  });

  it("opted out (flag off): real items fed, and an edit-mode drag writes exactly what RGL reported", () => {
    window.localStorage.setItem("helio.storyPanels", "off");
    const ctx = setup();
    act(() => void ctx.store.dispatch(setEditingLayoutDashboardId("d1")));
    expect(
      props()
        .layouts.lg.map((item) => item.i)
        .sort(),
    ).toEqual(["a", "b", "c"]);
    expect(document.querySelectorAll(".story-card")).toHaveLength(0);
    act(() => props().onDragStart());
    act(() => {
      props().onDragStop();
      props().onLayoutChange(
        [
          { i: "a", x: 0, y: 9, w: 6, h: 5 },
          { i: "b", x: 6, y: 0, w: 6, h: 5 },
          { i: "c", x: 0, y: 5, w: 6, h: 4 },
        ],
        undefined,
      );
    });
    expect(ctx.storeLayoutNow().lg).toEqual([
      { panelId: "a", x: 0, y: 9, w: 6, h: 5 },
      { panelId: "b", x: 6, y: 0, w: 6, h: 5 },
      { panelId: "c", x: 0, y: 5, w: 6, h: 4 },
    ]);
  });

  it("renders nothing different with the flag off", () => {
    window.localStorage.setItem("helio.storyPanels", "off");
    setup();
    expect(
      props()
        .layouts.lg.map((item) => item.i)
        .sort(),
    ).toEqual(["a", "b", "c"]);
  });
});
