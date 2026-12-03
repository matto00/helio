import { act, fireEvent, screen, within } from "@testing-library/react";
import { renderWithStore } from "../../../test/renderWithStore";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { settleChartMount } from "../../../test/settleChartMount";
import { getOutputById as getOutputByIdRequest } from "../../pipelines/services/outputService";
import { usePanelData } from "../hooks/usePanelData";
import { usePanelPolling } from "../hooks/usePanelPolling";
import { usePanelRunRefresh } from "../hooks/usePanelRunRefresh";
import type { Output } from "../../pipelines/types/output";
import { PanelCard } from "./PanelCard";
import { ownDashboardsInThisFile } from "../../../test/seedOwnedDashboard";

// HEL-1780 D1 planned fixture migration: the panels rendered here belong to dashboards the caller owns.
ownDashboardsInThisFile("dashboard-1");

// HEL-1600 -- stands in for GET /api/outputs/:id/history, which this test reaches but does not exercise
// (the network guard fails an unmocked request); rejects (a plain Error) in place of the AxiosError network failure.
jest.mock("../history/outputHistoryService", () => ({
  ...jest.requireActual("../history/outputHistoryService"),
  fetchOutputHistory: jest.fn(() =>
    Promise.reject(new Error("fetchOutputHistory: unmocked request stubbed (HEL-1600)")),
  ),
}));

// HEL-588 tasks.md 6.5/6.6 — a dedicated file (mirrors PanelCard.inspect.test.tsx's own
// rationale) covering the cross-filter's effect at PanelCard's usePanelData call site: a sibling
// panel narrows, the originating panel never does, and an unmatched panel is unaffected.

// evaluation-3.md CR2 — same echarts mock as PanelCard.inspect.test.tsx, needed
// only by the "grid vs Fullscreen Inspect agreement" describe block below
// (harmless for the table/metric tests above, which never render ChartPanel).
type MockClickHandlers = Record<string, (params: unknown) => void>;

interface MockChartNode extends HTMLDivElement {
  __onEvents?: MockClickHandlers;
}

jest.mock("echarts-for-react/lib/core", () => ({
  __esModule: true,
  default: ({ onEvents }: { option: unknown; onEvents?: MockClickHandlers }) => (
    <div
      ref={(el) => {
        if (el) (el as MockChartNode).__onEvents = onEvents;
      }}
      data-testid="echarts"
    />
  ),
}));

jest.mock("./echartsCore", () => ({ __esModule: true, default: {} }));

jest.mock("../hooks/usePanelData", () => ({ usePanelData: jest.fn() }));

jest.mock("../hooks/usePanelPolling", () => ({ usePanelPolling: jest.fn() }));

jest.mock("../hooks/usePanelRunRefresh", () => ({ usePanelRunRefresh: jest.fn() }));

jest.mock("../../pipelines/services/outputService", () => ({
  getAssertionStatus: jest.fn(() => new Promise(() => {})),
  getOutputById: jest.fn(),
}));

const mockUsePanelData = jest.mocked(usePanelData);

const mockUsePanelPolling = jest.mocked(usePanelPolling);

const mockUsePanelRunRefresh = jest.mocked(usePanelRunRefresh);

const getOutputByIdMock = jest.mocked(getOutputByIdRequest);

const headers = ["quarter", "revenue"];

const rawRows = [
  ["Q1", "100"],
  ["Q1", "150"],
  ["Q2", "120"],
];

beforeEach(() => {
  jest.clearAllMocks();
  mockUsePanelPolling.mockReturnValue(undefined);
  mockUsePanelRunRefresh.mockReturnValue(undefined);
  mockUsePanelData.mockReturnValue({
    data: null,
    rawRows,
    headers,
    isLoading: false,
    error: null,
    errorKind: null,
    noData: false,
    neverMaterialized: false,
    rowsTruncated: false,
    refresh: jest.fn(),
    queueRefresh: jest.fn(),
    isRefreshing: false,
  });
});

function renderPanelCard(
  panelId: string,
  options: { seedPaginationRows?: Record<string, unknown>[] } = {},
) {
  const panel = makeOutputPanel({ id: panelId, title: "Revenue" });
  return renderWithStore(
    <PanelCard
      panel={panel}
      theme="dark"
      isDragging={false}
      dashboardId="dashboard-1"
      isEditingTitle={false}
      editingTitle=""
      editingTitleError={null}
      isConfirmingDelete={false}
      onMouseDown={jest.fn()}
      onCardClick={jest.fn()}
      onStartEdit={jest.fn()}
      onTitleChange={jest.fn()}
      onTitleKeyDown={jest.fn()}
      onTitleBlur={jest.fn()}
      onRequestDelete={jest.fn()}
      onCancelDelete={jest.fn()}
      onDetail={jest.fn()}
    />,
    {
      panels: {
        items: [panel],
        crossFilter: { panelId: "origin-panel", dimension: "quarter", value: "Q1", series: "" },
        ...(options.seedPaginationRows
          ? {
              paginationState: {
                [panelId]: {
                  currentPage: 0,
                  hasMore: false,
                  isLoadingMore: false,
                  rows: options.seedPaginationRows,
                  materialized: true,
                  total: options.seedPaginationRows.length,
                },
              },
            }
          : {}),
      },
    },
  );
}

// evaluation-3.md CR1/CR2 — the grid-context and Fullscreen-nested
// `PanelInspectView` mounts must show the SAME row content for the identical
// click selection while a cross-filter is active, using a DIMENSION-MISMATCH
// panel (per evaluation-3.md's own repro rationale: a same-dimension panel
// masks this exact bug, since the cross-filter's own narrowing and the
// click-selection's narrowing would coincide either way).
describe("PanelCard — HEL-588 grid vs Fullscreen Inspect agree on row content (evaluation-3.md CR1/CR2)", () => {
  beforeEach(() => {
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
    });
  });

  // Plotted by "region", filterable by "quarter" via an unrelated
  // fieldMapping slot — no correlation between the two columns, so the
  // dashboard's quarter=Q1 cross-filter and a region=West click selection
  // narrow to DIFFERENT, overlapping-but-not-identical subsets: this is what
  // makes "Fullscreen silently uses the wrong (unfiltered) rows" visible.
  function makeChartOutput(): Output {
    return {
      id: "output-1",
      pipelineId: "pipe-1",
      ownerId: "u1",
      name: "Revenue",
      kind: "chart",
      config: {
        chartType: "line",
        fieldMapping: { xAxis: "region", yAxis: "revenue", annotation: "quarter" },
      },
      schema: [],
      createdAt: "",
      updatedAt: "",
    };
  }

  const chartHeaders = ["region", "revenue", "quarter"];
  const chartRawRows = [
    ["East", "100", "Q1"],
    ["West", "105", "Q1"],
    ["East", "200", "Q2"],
    ["West", "205", "Q2"],
    ["East", "300", "Q3"],
    ["West", "305", "Q3"],
    ["East", "400", "Q4"],
    ["West", "405", "Q4"],
  ];

  it("Fullscreen's nested Inspect shows the SAME narrowed row as the grid card's, not every quarter", async () => {
    getOutputByIdMock.mockResolvedValue(makeChartOutput());
    mockUsePanelData.mockReturnValue({
      data: null,
      rawRows: chartRawRows,
      headers: chartHeaders,
      isLoading: false,
      error: null,
      errorKind: null,
      noData: false,
      neverMaterialized: false,
      rowsTruncated: false,
      refresh: jest.fn(),
      queueRefresh: jest.fn(),
      isRefreshing: false,
    });
    // crossFilter dimension="quarter", value="Q1" (renderPanelCard's default).
    renderPanelCard("panel-sibling");

    // --- Grid-context: click "West" on the chart, open Inspect, assert exactly 1 row.
    await settleChartMount(getOutputByIdMock);
    const gridChart = screen.getAllByTestId("echarts")[0] as MockChartNode;
    fireEvent.click(screen.getByRole("button", { name: "Revenue panel actions" }));
    fireEvent.click(screen.getByRole("menuitem", { name: "Inspect" }));
    const gridInspect = screen.getByRole("dialog", { name: "Inspect Revenue" });
    // Nothing selected yet — click the chart now that Inspect is mounted.
    // `act(...)` (not a bare call) flushes Modal's `[open]` effect
    // synchronously — without it, `showModal()` never actually runs in this
    // test environment, matching PanelCard.inspect.test.tsx's own pattern.
    act(() => {
      gridChart.__onEvents?.click({ componentType: "series", name: "West" });
    });

    within(gridInspect).getByText("Showing rows for region: West");
    expect(within(gridInspect).getByText("105")).toBeInTheDocument();
    expect(within(gridInspect).queryByText("205")).not.toBeInTheDocument();
    expect(within(gridInspect).queryByText("305")).not.toBeInTheDocument();
    expect(within(gridInspect).queryByText("405")).not.toBeInTheDocument();

    // --- Fullscreen: open it, click its OWN chart instance for the same "West" point.
    // (The grid Inspect is left open — jsdom has no real dialog-stacking to
    // worry about, and every query below is scoped `within(fullscreenDialog)`
    // so it can never accidentally match the grid's own still-open Inspect.)
    fireEvent.click(screen.getByRole("button", { name: "Fullscreen Revenue" }));
    const fullscreenDialog = screen.getByRole("dialog", { name: "Revenue fullscreen" });
    // Fullscreen's `OutputPanelContent` reads the Output through `useOutputMeta`, which serves the
    // grid card's result from `outputMetaCache`, so `getOutputById` is called once in this whole
    // test; the lazy `ChartPanel` is already loaded by the grid chart. The Fullscreen chart
    // therefore mounts synchronously on the click and needs no wait.
    const fullscreenChart = within(fullscreenDialog).getByTestId("echarts") as MockChartNode;
    act(() => {
      fullscreenChart.__onEvents?.click({ componentType: "series", name: "West" });
    });

    const fullscreenInspect = within(fullscreenDialog).getByRole("dialog", {
      name: "Inspect Revenue",
    });
    within(fullscreenInspect).getByText("Showing rows for region: West");

    // THE regression this test guards: Fullscreen's nested Inspect must show
    // the SAME single Q1/West row — never all 4 quarters' West rows (the bug:
    // a shared, un-filtered rawRows/headers prop feeding both PanelContent
    // and the nested Inspect).
    expect(within(fullscreenInspect).getByText("105")).toBeInTheDocument();
    expect(within(fullscreenInspect).queryByText("205")).not.toBeInTheDocument();
    expect(within(fullscreenInspect).queryByText("305")).not.toBeInTheDocument();
    expect(within(fullscreenInspect).queryByText("405")).not.toBeInTheDocument();
  });
});
