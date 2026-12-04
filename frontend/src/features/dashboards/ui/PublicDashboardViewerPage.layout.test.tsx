import { act, screen, waitFor } from "@testing-library/react";
import { httpClient } from "../../../services/httpClient";
import * as publicDashboardService from "../services/publicDashboardService";
import * as panelService from "../../panels/services/panelService";
import { makeFormPanel, makeOutputPanel } from "../../../test/panelFixtures";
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
// The REAL `useContainerWidth` contract (react-grid-layout 2.2.4): it starts at `initialWidth` 1280 and measures in a
// passive effect after the first commit; with `measureBeforeMount: true`, `mounted` stays false until that measurement.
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
function resizeTo(width: number) {
  mockContainerWidth = width;
  act(() => mockWidthListeners.forEach((l) => l(width)));
}

jest.mock("../services/publicDashboardService", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").publicDashboardServiceMock(),
);

// A form panel must never reach the signed-in FormRenderer (submit path + authenticated schema route).
jest.mock("../../panels/ui/renderers/FormRenderer", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").FormRendererMock(),
);

jest.mock("../../panels/services/panelService", () =>
  require("../test/PublicDashboardViewerPageLayoutMockFactories").panelServiceMock(),
);

const fetchPanelsMock = jest.mocked(publicDashboardService.fetchPublicDashboardPanels);
const fetchRowsMock = jest.mocked(publicDashboardService.fetchPublicPanelRows);
const fetchMetaMock = jest.mocked(publicDashboardService.fetchPublicOutputMeta);
const fetchFormSchemaMock = jest.mocked(publicDashboardService.fetchPublicFormSchema);
const submitFormPanelMock = jest.mocked(panelService.submitFormPanel);

// Two columns at every breakpoint that has one: the output on the left, the markdown on its right, the image below.
const twoColumn: DashboardLayout = {
  lg: [item("out", 0, 0, 6, 6), item("md", 6, 0, 6, 6), item("img", 0, 6, 12, 5)],
  md: [item("out", 0, 0, 5, 6), item("md", 5, 0, 5, 6), item("img", 0, 6, 10, 5)],
  sm: [item("out", 0, 0, 3, 6), item("md", 3, 0, 3, 6), item("img", 0, 6, 6, 5)],
  xs: [item("out", 0, 0, 2, 6), item("md", 0, 6, 2, 6), item("img", 0, 12, 2, 5)],
};

const outputPanel = makeOutputPanel({
  id: "out",
  dashboardId: "dash-1",
  title: "Sales",
  config: { outputId: "o1", controls: [] },
});

/** Markdown mounted and the output panel's rows loaded, so no state update lands after the test. */
async function settled() {
  await screen.findByTestId("markdown-content");
  await screen.findByText("east");
}

function cell(container: HTMLElement, panelId: string): HTMLElement {
  const el = container.querySelector<HTMLElement>(`[data-panel-id="${panelId}"]`);
  if (!el) throw new Error(`no grid cell for ${panelId}`);
  return el;
}

/** The translate(x, y) RGL puts on a positioned item. */
function position(el: HTMLElement): { x: number; y: number } {
  const m = /translate\((-?[\d.]+)px,\s*(-?[\d.]+)px\)/.exec(el.style.transform);
  if (!m) throw new Error(`no translate on ${el.outerHTML.slice(0, 120)}`);
  return { x: Number(m[1]), y: Number(m[2]) };
}

beforeEach(() => {
  mockContainerWidth = 1408;
  fetchPanelsMock.mockReset();
  fetchRowsMock.mockReset().mockResolvedValue({
    items: [{ region: "east" }],
    total: 1,
    offset: 0,
    limit: 200,
  });
  fetchMetaMock.mockReset().mockResolvedValue({
    kind: "table",
    config: {},
    schema: [{ name: "region", type: "string" }],
    ownerId: null,
  });
  fetchFormSchemaMock.mockReset();
  submitFormPanelMock.mockReset();
});

describe("PublicDashboardViewerPage grid layout (HEL-1587)", () => {
  it("places the panels side by side at md from the stored md layout (a 1440px viewport is a ~1408px container)", async () => {
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([outputPanel, markdownPanel, imagePanel], twoColumn),
    );
    const { container } = renderViewer();
    await settled();
    expect(container.querySelector("ul[aria-label='Dashboard panels']")).toBeNull();
    const out = position(cell(container, "out"));
    const md = position(cell(container, "md"));
    const img = position(cell(container, "img"));
    expect(out.y).toBe(md.y);
    expect(md.x).toBeGreaterThan(out.x);
    // md breakpoint: 5 of 10 columns, so the second column starts at half the container (minus half a gutter).
    expect(md.x).toBe(710);
    expect(img.y).toBeGreaterThan(out.y);
    // The grid root exposes the processed-width custom property (HEL-1413) the e2e waits on.
    expect(container.querySelector<HTMLElement>(".public-dashboard-viewer__grid")).not.toBeNull();
    expect(
      container.querySelector<HTMLElement>("[style*='--panel-grid-processed-width']"),
    ).not.toBeNull();
  });

  it("resolves lg for a container of 1440px or more (12 columns, lg items)", async () => {
    mockContainerWidth = 1500;
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([outputPanel, markdownPanel, imagePanel], twoColumn),
    );
    const { container } = renderViewer();
    await settled();
    // lg: 6 of 12 columns; md: 5 of 10: both are half, so tell them apart by the item width instead.
    const md = cell(container, "md");
    expect(position(md).x).toBe(756);
    expect(parseFloat(md.style.width)).toBe(744);
  });

  it("resolves sm for 768-1099px", async () => {
    mockContainerWidth = 900;
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([outputPanel, markdownPanel, imagePanel], twoColumn),
    );
    const { container } = renderViewer();
    await settled();
    // sm layout: second item at column 3 of 6 -> half the width.
    expect(position(cell(container, "md")).x).toBe(456);
  });

  it("keeps the existing stacked list below 768px", async () => {
    mockContainerWidth = 343;
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([outputPanel, markdownPanel, imagePanel], twoColumn),
    );
    const { container } = renderViewer();
    await settled();
    expect(container.querySelector("ul[aria-label='Dashboard panels']")).not.toBeNull();
    expect(container.querySelector(".react-grid-layout")).toBeNull();
  });

  it("mounts each panel body once on a phone cold load (never the grid at the 1280px default first)", async () => {
    mockContainerWidth = 343;
    fetchFormSchemaMock.mockResolvedValue({ fields: [] });
    const frm = makeFormPanel({
      id: "frm",
      dashboardId: "dash-1",
      title: "Intake",
      config: {
        dataSourceId: "ds-1",
        fields: [{ sourceField: "qty", control: "number" }],
        submit: { writeMode: "append" },
      },
    });
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([outputPanel, markdownPanel, frm], twoColumn),
    );
    const { container } = renderViewer();
    await settled();
    await waitFor(() => expect(fetchFormSchemaMock).toHaveBeenCalled());
    expect(container.querySelector("ul[aria-label='Dashboard panels']")).not.toBeNull();
    expect(container.querySelector(".react-grid-layout")).toBeNull();
    expect(fetchRowsMock).toHaveBeenCalledTimes(1);
    expect(fetchMetaMock).toHaveBeenCalledTimes(1);
    expect(fetchFormSchemaMock).toHaveBeenCalledTimes(1);
  });

  it("orders the phone stack by the stored xs layout (y, then x), not the API order", async () => {
    mockContainerWidth = 343;
    // API order is newest first: markdown, image, output. The xs layout reads output, markdown, image.
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([markdownPanel, imagePanel, outputPanel], twoColumn),
    );
    const { container } = renderViewer();
    await settled();
    const titles = Array.from(
      container.querySelectorAll(".public-dashboard-viewer__panel-title"),
    ).map((el) => el.textContent);
    expect(titles).toEqual(["Sales", "Story", "Photo"]);
  });

  it("puts the output panel's provenance trigger beside its title, in the card's title row (grid and stack)", async () => {
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([outputPanel, markdownPanel, imagePanel], twoColumn),
    );
    const grid = renderViewer();
    await settled();
    const gridRow = grid.container.querySelector(
      `[data-panel-id="out"] .public-dashboard-viewer__title-row`,
    );
    expect(gridRow?.querySelector("h2.panel-grid-card__title")?.textContent).toBe("Sales");
    expect(gridRow?.querySelector("button[aria-label='Data provenance']")).not.toBeNull();
    expect(gridRow?.querySelector("h2 button")).toBeNull();
    expect(grid.container.querySelector(".public-dashboard-viewer__provenance-row")).toBeNull();
    // Non-output panels get no trigger.
    expect(
      grid.container.querySelector(`[data-panel-id="md"] button[aria-label='Data provenance']`),
    ).toBeNull();
    grid.unmount();

    mockContainerWidth = 343;
    const stack = renderViewer();
    await settled();
    const stackRow = stack.container.querySelector(".public-dashboard-viewer__title-row");
    expect(stackRow?.querySelector(".public-dashboard-viewer__panel-title")?.textContent).toBe(
      "Sales",
    );
    expect(stackRow?.querySelector("button[aria-label='Data provenance']")).not.toBeNull();
  });

  it("keeps a vertical gap at its stored y (noCompactor), not pulled up", async () => {
    const gap: DashboardLayout = {
      ...twoColumn,
      md: [item("out", 0, 0, 5, 4), item("md", 5, 10, 5, 4), item("img", 0, 20, 10, 4)],
    };
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([outputPanel, markdownPanel, imagePanel], gap),
    );
    const { container } = renderViewer();
    await settled();
    // row step = rowHeight 52 + gutter 12
    expect(position(cell(container, "md")).y).toBe(10 * 64);
    expect(position(cell(container, "img")).y).toBe(20 * 64);
  });

  it("marks a minimum-height cell data-short-card, as the signed-in grid does", async () => {
    const short: DashboardLayout = {
      ...twoColumn,
      md: [item("out", 0, 0, 5, 4), item("md", 5, 0, 5, 8), item("img", 0, 8, 10, 5)],
    };
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([outputPanel, markdownPanel, imagePanel], short),
    );
    const { container } = renderViewer();
    await settled();
    expect(cell(container, "out").hasAttribute("data-short-card")).toBe(true);
    expect(cell(container, "md").hasAttribute("data-short-card")).toBe(false);
  });

  it("renders no drag, resize, edit or menu affordance on any cell", async () => {
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([outputPanel, markdownPanel, imagePanel], twoColumn),
    );
    const { container } = renderViewer();
    await settled();
    // react-grid-layout marks every item `react-resizable-hide` (its stylesheet hides the handle) when resizing is off.
    const items = container.querySelectorAll(".react-grid-item");
    expect(items.length).toBe(3);
    items.forEach((el) => {
      expect(el.classList.contains("react-resizable-hide")).toBe(true);
      expect(el.classList.contains("react-draggable")).toBe(false);
    });
    expect(container.querySelector(".panel-grid-card__handle")).toBeNull();
    expect(container.querySelector(".react-draggable-dragging")).toBeNull();
    expect(screen.queryByRole("button", { name: /actions|edit|delete|resize/i })).toBeNull();
  });

  it("sends no layout save or repair request for the dashboard's owner, across breakpoint changes", async () => {
    const patch = jest.spyOn(httpClient, "patch");
    const post = jest.spyOn(httpClient, "post");
    const put = jest.spyOn(httpClient, "put");
    fetchPanelsMock.mockResolvedValue(
      publicPanelsResult([outputPanel, markdownPanel, imagePanel], {
        ...twoColumn,
        // a stored-bad (overlapping) md layout is what the signed-in grid would repair
        md: [item("out", 0, 0, 5, 6), item("md", 0, 0, 5, 6), item("img", 0, 0, 10, 5)],
      }),
    );
    const { container } = renderViewer("owner-user");
    await settled();
    for (const w of [1500, 900, 343, 1408]) resizeTo(w);
    expect(container.querySelector("ul[aria-label='Dashboard panels']")).toBeNull();
    expect(patch).not.toHaveBeenCalled();
    expect(put).not.toHaveBeenCalled();
    const writes = post.mock.calls.map((c) => String(c[0]));
    expect(
      writes.filter((u) => u.includes("/layout/repair") || u.includes("/dashboards/")),
    ).toEqual([]);
    patch.mockRestore();
    post.mockRestore();
    put.mockRestore();
  });
});
