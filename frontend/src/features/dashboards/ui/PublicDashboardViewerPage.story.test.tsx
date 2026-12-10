// POC (story panels) on the public share viewer: adjacent same-title panels merge into one READ-ONLY story, in the grid
// (>= 768px) and in the stacked list, with the role-default arrangement. The story fetches nothing beyond what the
// viewer fetches with the flag off (the public panel list, and each member's public output-meta and rows, once), never
// reads an authenticated route, and writes no story preference. With the flag off the viewer is unchanged.

import type { Panel } from "../../panels/types/panel";
import { act, screen, waitFor, within } from "@testing-library/react";

import { httpClient } from "../../../services/httpClient";
import * as publicDashboardService from "../services/publicDashboardService";
import * as historyService from "../../panels/history/outputHistoryService";
import { resetHistoryCache } from "../../panels/history/outputHistoryCache";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { publicPanelsResult } from "../../../test/publicPanelsResult";
import type { DashboardLayout } from "../types/dashboard";
import {
  mockWidthListeners,
  item,
  markdownPanel,
  imagePanel,
  renderViewer,
} from "../test/PublicDashboardViewerPageLayoutFixtures";

let mockContainerWidth = 1408;
jest.mock("react-grid-layout", () => {
  const React = require("react") as typeof import("react");
  return {
    ...jest.requireActual("react-grid-layout"),
    useContainerWidth: (options?: { measureBeforeMount?: boolean }) => {
      const [state, setState] = React.useState({
        width: 1280,
        mounted: !options?.measureBeforeMount,
      });
      React.useEffect(() => {
        setState({ width: mockContainerWidth, mounted: true });
        const listener = (width: number) => setState({ width, mounted: true });
        mockWidthListeners.add(listener);
        return () => {
          mockWidthListeners.delete(listener);
        };
      }, []);
      return { ...state, containerRef: { current: null }, measureWidth: () => undefined };
    },
  };
});

jest.mock("../services/publicDashboardService", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").publicDashboardServiceMock(),
);
jest.mock("../../panels/ui/renderers/FormRenderer", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").FormRendererMock(),
);
jest.mock("../../panels/services/panelService", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").panelServiceMock(),
);
// A metric's comparison reads the public history route (the share view does that today); held pending here.
jest.mock("../../panels/history/outputHistoryService", () => ({
  fetchOutputHistory: jest.fn(() => new Promise(() => undefined)),
  fetchPublicOutputHistory: jest.fn(() => new Promise(() => undefined)),
}));
jest.mock("echarts-for-react/lib/core", () => ({
  __esModule: true,
  default: () => <div data-testid="echarts" />,
}));
jest.mock("../../panels/ui/echartsCore", () => ({ __esModule: true, default: {} }));

const fetchPanelsMock = jest.mocked(publicDashboardService.fetchPublicDashboardPanels);
const fetchRowsMock = jest.mocked(publicDashboardService.fetchPublicPanelRows);
const fetchMetaMock = jest.mocked(publicDashboardService.fetchPublicOutputMeta);
const fetchHistoryMock = jest.mocked(historyService.fetchOutputHistory);
const fetchPublicHistoryMock = jest.mocked(historyService.fetchPublicOutputHistory);

// "Launch": a table Output (read first), a metric Output, a markdown panel and an image, all adjacent; plus a panel
// titled "Sales" that never merges. Without the Outputs' kinds the table would lead the story (reading order); with
// them the metric strip leads and the table comes last.
const table = makeOutputPanel({
  id: "t",
  dashboardId: "dash-1",
  title: "Launch",
  config: { outputId: "o-t", controls: [] },
});
const metric = makeOutputPanel({
  id: "m",
  dashboardId: "dash-1",
  title: "Launch",
  config: { outputId: "o-m", controls: [] },
});
const text = { ...markdownPanel, title: "Launch" };
const photo = { ...imagePanel, title: "Launch" };
const sales = makeOutputPanel({
  id: "s",
  dashboardId: "dash-1",
  title: "Sales",
  config: { outputId: "o-s", controls: [] },
});
const panels = [sales, photo, text, metric, table];
const layout: DashboardLayout = {
  lg: [
    item("t", 0, 0, 6, 6),
    item("m", 6, 0, 6, 6),
    item("md", 0, 6, 12, 4),
    item("img", 0, 10, 12, 5),
    item("s", 0, 15, 12, 5),
  ],
  md: [
    item("t", 0, 0, 5, 6),
    item("m", 5, 0, 5, 6),
    item("md", 0, 6, 10, 4),
    item("img", 0, 10, 10, 5),
    item("s", 0, 15, 10, 5),
  ],
  sm: [],
  xs: [
    item("t", 0, 0, 2, 6),
    item("m", 0, 6, 2, 4),
    item("md", 0, 10, 2, 4),
    item("img", 0, 14, 2, 5),
    item("s", 0, 19, 2, 5),
  ],
};

function memberOrder(story: HTMLElement): string[] {
  return [...story.querySelectorAll<HTMLElement>("[data-story-media], [data-story-member]")].map(
    (el) => el.dataset.storyMedia ?? (el.dataset.storyMember as string),
  );
}

function callsPerPanel(mock: jest.Mock): Record<string, number> {
  const counts: Record<string, number> = {};
  for (const call of mock.mock.calls)
    counts[call[1] as string] = (counts[call[1] as string] ?? 0) + 1;
  return counts;
}

/** Every Output's rows have loaded and every story member has its kind. */
async function settled() {
  await waitFor(() => expect(screen.getAllByText("east").length).toBeGreaterThanOrEqual(1));
  await act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 0));
  });
}

let httpGet: jest.SpyInstance;
beforeEach(() => {
  mockContainerWidth = 1408;
  window.localStorage.clear();
  resetHistoryCache();
  httpGet = jest.spyOn(httpClient, "get");
  fetchPanelsMock.mockReset().mockResolvedValue(publicPanelsResult(panels, layout));
  fetchRowsMock.mockReset().mockResolvedValue({
    items: [{ region: "east", value: 3 }],
    total: 1,
    offset: 0,
    limit: 200,
  });
  fetchMetaMock.mockReset().mockImplementation(async (_dashboardId, panelId) => ({
    kind: panelId === "m" ? "metric" : "table",
    config: panelId === "m" ? { valueField: "value" } : {},
    schema: [
      { name: "region", type: "string" },
      { name: "value", type: "integer" },
    ],
    ownerId: null,
  }));
});
afterEach(() => {
  httpGet.mockRestore();
  window.localStorage.clear();
});

async function fetchCountsWithFlag(flag: "on" | "off", width: number) {
  window.localStorage.setItem("helio.storyPanels", flag);
  mockContainerWidth = width;
  const view = renderViewer();
  await settled();
  const counts = {
    panels: fetchPanelsMock.mock.calls.length,
    meta: callsPerPanel(fetchMetaMock),
    rows: callsPerPanel(fetchRowsMock),
    publicHistory: fetchPublicHistoryMock.mock.calls.length,
  };
  view.unmount();
  fetchPanelsMock.mockClear();
  fetchMetaMock.mockClear();
  fetchRowsMock.mockClear();
  fetchPublicHistoryMock.mockClear();
  // The history cache is module-level: without a reset the second viewer would reuse the first one's read.
  resetHistoryCache();
  return counts;
}

describe.each([
  ["grid", 1408],
  ["stacked list", 390],
])("PublicDashboardViewerPage stories, %s", (_name, width) => {
  it("merges the story once, with the title once, members in role order from their public kinds", async () => {
    window.localStorage.setItem("helio.storyPanels", "on");
    mockContainerWidth = width;
    const { container } = renderViewer();
    await settled();
    const stories = container.querySelectorAll<HTMLElement>("[role='region'][data-story-key]");
    expect(stories).toHaveLength(1);
    const story = stories[0];
    expect(within(story).getAllByRole("heading", { name: "Launch" })).toHaveLength(1);
    await waitFor(() => expect(memberOrder(story)).toEqual(["img", "m", "md", "t"]));
    expect(story.dataset.arrangement).toBe("stack");
    // No arrangement menu, no fullscreen, no refresh: the members' only controls are the share view's own.
    expect(
      within(story).queryByRole("button", { name: /arrangement|fullscreen|refresh/i }),
    ).toBeNull();
    // "Sales" stays its own panel.
    expect(screen.getAllByText("Sales")).toHaveLength(1);
  });

  it("fetches exactly what the flag-off viewer fetches, and no authenticated route", async () => {
    const off = await fetchCountsWithFlag("off", width);
    const on = await fetchCountsWithFlag("on", width);
    // The same list, meta and rows reads; history (the metric's comparison, same public route either way) no more often.
    expect({ ...on, publicHistory: null }).toEqual({ ...off, publicHistory: null });
    expect(on.publicHistory).toBeGreaterThanOrEqual(1);
    expect(on.publicHistory).toBeLessThanOrEqual(off.publicHistory);
    expect(on.meta).toEqual({ t: 1, m: 1, s: 1 });
    expect(on.rows).toEqual({ t: 1, m: 1, s: 1 });
    expect(httpGet).not.toHaveBeenCalled();
    expect(fetchHistoryMock).not.toHaveBeenCalled();
  });

  it("writes no story preference to localStorage", async () => {
    window.localStorage.setItem("helio.storyPanels", "on");
    mockContainerWidth = width;
    const setItem = jest.spyOn(Storage.prototype, "setItem");
    renderViewer();
    await settled();
    expect(setItem.mock.calls.filter(([key]) => key.startsWith("helio.story"))).toEqual([]);
    setItem.mockRestore();
  });

  it("never merges the members of a stored group into an automatic story (HEL-2028 task 6.6)", async () => {
    window.localStorage.setItem("helio.storyPanels", "on");
    mockContainerWidth = width;
    const storedGroup = {
      ...makeOutputPanel({ id: "g", dashboardId: "dash-1", title: "Held" }),
      type: "group",
      config: {
        members: [{ panelId: "t" }, { panelId: "m" }, { panelId: "md" }, { panelId: "img" }],
        arrangement: "auto",
      },
    } as unknown as Panel;
    fetchPanelsMock.mockResolvedValue(publicPanelsResult([storedGroup, ...panels], layout));
    const { container } = renderViewer();
    await settled();
    expect(container.querySelector("[data-story-key]")).toBeNull();
    expect(screen.getAllByText("Launch")).toHaveLength(4);
  });

  it("with the flag off draws every panel on its own", async () => {
    window.localStorage.setItem("helio.storyPanels", "off");
    mockContainerWidth = width;
    const { container } = renderViewer();
    await settled();
    expect(container.querySelector("[data-story-key]")).toBeNull();
    expect(screen.getAllByText("Launch")).toHaveLength(4);
  });
});

describe("PublicDashboardViewerPage stories, grid placement", () => {
  it("places the story as one item over its members' box, as wide as the full-width panel below it", async () => {
    window.localStorage.setItem("helio.storyPanels", "on");
    const { container } = renderViewer();
    await settled();
    const storyItem = container.querySelector<HTMLElement>(".react-grid-item[data-story-key]");
    const salesItem = container.querySelector<HTMLElement>(".react-grid-item[data-panel-id='s']");
    if (!storyItem || !salesItem) throw new Error("missing grid items");
    expect(storyItem.style.width).toBe(salesItem.style.width);
    const y = (el: HTMLElement) =>
      Number(/translate\(-?[\d.]+px,\s*(-?[\d.]+)px\)/.exec(el.style.transform)?.[1]);
    expect(y(storyItem)).toBe(0);
    expect(y(salesItem)).toBeGreaterThan(0);
  });
});
