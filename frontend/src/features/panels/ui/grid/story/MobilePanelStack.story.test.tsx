// POC (story panels) on the phone stack: adjacent same-title panels in the xs layout the stack orders by merge into one
// stacked card (title once, members in `planStory` order), each member keeps its own detail view, and with the flag off
// the stack is exactly one card per panel.

import { fireEvent, screen, within } from "@testing-library/react";

import { renderWithStore } from "../../../../../test/renderWithStore";
import {
  makeImagePanel,
  makeMarkdownPanel,
  makeOutputPanel,
} from "../../../../../test/panelFixtures";
import { defaultDashboardLayout } from "../../../../dashboards/state/dashboardLayout";
import { ownDashboardsInThisFile } from "../../../../../test/seedOwnedDashboard";
import { MobilePanelStack } from "../MobilePanelStack";

ownDashboardsInThisFile("dashboard-1");

jest.mock("../../../../pipelines/services/outputService", () => ({
  ...jest.requireActual("../../../../pipelines/services/outputService"),
  getOutputById: jest.fn(() => Promise.reject(new Error("getOutputById: unmocked (story test)"))),
}));
jest.mock("echarts-for-react/lib/core", () => ({
  __esModule: true,
  default: () => <div data-testid="echarts" />,
}));
jest.mock("../../echartsCore", () => ({ __esModule: true, default: {} }));
const mounts = new Map<string, number>();
jest.mock("../../../hooks/usePanelData", () => {
  const React = require("react") as typeof import("react");
  return {
    usePanelData: jest.fn((panel: { id: string; type: string }) => {
      React.useEffect(() => {
        mounts.set(panel.id, (mounts.get(panel.id) ?? 0) + 1);
      }, [panel.id]);
      return {
        data: null,
        rawRows: null,
        headers: null,
        isLoading: false,
        error: null,
        errorKind: null,
        noData: panel.type === "output",
        neverMaterialized: false,
        rowsTruncated: false,
        refresh: jest.fn(),
        queueRefresh: jest.fn(),
        isRefreshing: false,
      };
    }),
  };
});
jest.mock("../../../hooks/usePanelPolling", () => ({ usePanelPolling: jest.fn() }));
jest.mock("../../../services/panelService", () => ({ updatePanelColumnWidths: jest.fn() }));
jest.mock("../../../provenance/provenanceService", () => ({
  fetchOutputProvenance: jest.fn(),
  fetchPublicProvenance: jest.fn(),
}));

// Reading order in xs: the output (y 0), the markdown (y 4), the image (y 8), then an unrelated "Notes" panel.
const out = makeOutputPanel({ id: "p-out", dashboardId: "dashboard-1", title: "Launch" });
const text = makeMarkdownPanel({
  id: "p-md",
  dashboardId: "dashboard-1",
  title: "Launch",
  config: { content: "Launch notes body" },
});
const image = makeImagePanel({
  id: "p-img",
  dashboardId: "dashboard-1",
  title: "launch ",
  config: { imageUrl: "/api/uploads/image/x" },
});
const notes = makeMarkdownPanel({
  id: "p-notes",
  dashboardId: "dashboard-1",
  title: "Notes",
  config: { content: "Other notes" },
});
const panels = [notes, image, text, out];
const layout = {
  ...defaultDashboardLayout,
  xs: [
    { panelId: "p-out", x: 0, y: 0, w: 2, h: 4 },
    { panelId: "p-md", x: 0, y: 4, w: 2, h: 4 },
    { panelId: "p-img", x: 0, y: 8, w: 2, h: 4 },
    { panelId: "p-notes", x: 0, y: 12, w: 2, h: 4 },
  ],
};

function renderStack() {
  return renderWithStore(
    <MobilePanelStack panels={panels} layout={layout} containerWidth={390} />,
    { panels: { items: panels } },
  );
}

beforeEach(() => {
  mounts.clear();
  window.localStorage.clear();
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});
afterAll(() => window.localStorage.clear());

describe("MobilePanelStack stories (flag on)", () => {
  beforeEach(() => window.localStorage.setItem("helio.storyPanels", "on"));

  it("never merges members of a stored group into an automatic story (HEL-2028 task 6.6)", () => {
    const { container } = renderWithStore(
      <MobilePanelStack
        panels={panels}
        layout={layout}
        containerWidth={390}
        groupedIds={new Set(["p-out", "p-md", "p-img"])}
      />,
      { panels: { items: panels } },
    );
    expect(container.querySelectorAll(".mobile-panel-stack > *")).toHaveLength(4);
    expect(container.querySelector("[data-story-key]")).toBeNull();
  });

  it("merges the adjacent same-title panels into one card: title once, members in role order, at the first member's place", () => {
    const { container } = renderStack();
    const items = [...container.querySelectorAll(".mobile-panel-stack > *")];
    expect(items).toHaveLength(2);
    const story = screen.getByRole("region", { name: "Launch" });
    expect(items[0]).toBe(story);
    expect(within(story).getAllByRole("heading")).toHaveLength(1);
    // media first, then text, then the Output (its kind is unknown here, so it ranks last).
    const order = [...story.querySelectorAll("[data-story-media], [data-story-member]")].map(
      (el) => (el as HTMLElement).dataset.storyMedia ?? (el as HTMLElement).dataset.storyMember,
    );
    expect(order).toEqual(["p-img", "p-md", "p-out"]);
    expect(items[1].querySelector(".panel-grid-card__title")?.textContent).toBe("Notes");
  });

  it("mounts each member's own data hook exactly once", () => {
    renderStack();
    expect(Object.fromEntries(mounts)).toEqual({ "p-out": 1, "p-md": 1, "p-notes": 1 });
  });

  it("keeps the per-panel provenance trigger on the Output member, and draws no empty row for the others", () => {
    renderStack();
    const story = screen.getByRole("region", { name: "Launch" });
    expect(story.querySelectorAll(".story-card__member-head")).toHaveLength(1);
    const trigger = within(story).getByRole("button", { name: "Data provenance" });
    expect(trigger.closest("[data-story-member]")?.getAttribute("data-story-member")).toBe("p-out");
  });

  it("a tap on a member opens that member's detail view", async () => {
    renderStack();
    fireEvent.click(await screen.findByText("Launch notes body"));
    const dialog = await screen.findByRole("dialog");
    // The markdown member's own detail view: it shows that member's content.
    expect(await within(dialog).findByText("Launch notes body")).toBeInTheDocument();
  });

  it("falls back to stack for a stored media-left arrangement and keeps overlay", () => {
    window.localStorage.setItem("helio.storyArrangement.dashboard-1.launch", "media-left");
    const { unmount } = renderStack();
    expect(screen.getByRole("region", { name: "Launch" }).dataset.arrangement).toBe("stack");
    unmount();
    window.localStorage.setItem("helio.storyArrangement.dashboard-1.launch", "overlay");
    renderStack();
    const story = screen.getByRole("region", { name: "Launch" });
    expect(story.dataset.arrangement).toBe("overlay");
    // The title sits on the image, once.
    expect(story.querySelector(".story-card__overlay-title")?.textContent).toBe("Launch");
    expect(within(story).getAllByRole("heading")).toHaveLength(1);
  });

  it("writes no story preference to localStorage", () => {
    const setItem = jest.spyOn(Storage.prototype, "setItem");
    renderStack();
    expect(setItem.mock.calls.filter(([key]) => key.startsWith("helio.story"))).toEqual([]);
    setItem.mockRestore();
  });
});

describe("MobilePanelStack stories (flag off)", () => {
  beforeEach(() => window.localStorage.setItem("helio.storyPanels", "off"));

  it("renders one card per panel, exactly as before", () => {
    const { container } = renderStack();
    expect(container.querySelector("[data-story-key]")).toBeNull();
    const titles = [
      ...container.querySelectorAll(".mobile-panel-stack__item .panel-grid-card__title"),
    ].map((el) => el.textContent);
    // HEL-2134: the heading now shows the trimmed display title ("launch " rendered with a trailing space before).
    expect(titles).toEqual(["Launch", "Launch", "launch", "Notes"]);
  });
});
