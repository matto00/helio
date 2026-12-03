import { fireEvent, render, screen } from "@testing-library/react";
import { renderWithStore } from "../../../test/renderWithStore";
import { settleChartMount, settleMocks } from "../../../test/settleChartMount";
import { PanelContent } from "./PanelContent";
import type { ChartPanelProps } from "./ChartPanel";
import { makeOutputPanel, makeTextPanel } from "../../../test/panelFixtures";
import { getOutputById as getOutputByIdRequest } from "../../pipelines/services/outputService";
import { makeOutput } from "../test/PanelContentHelpers";

// HEL-1600 -- stands in for GET /api/outputs/:id/history, which this test reaches but does not exercise
// (the network guard fails an unmocked request); rejects (a plain Error) in place of the AxiosError network failure.
jest.mock("../history/outputHistoryService", () => ({
  ...jest.requireActual("../history/outputHistoryService"),
  fetchOutputHistory: jest.fn(() =>
    Promise.reject(new Error("fetchOutputHistory: unmocked request stubbed (HEL-1600)")),
  ),
}));

// HEL-1744 -- an insight panel reads its stored insight (here: none yet), which this test reaches but does not exercise.
jest.mock("../insight/insightService", () => ({
  ...jest.requireActual("../insight/insightService"),
  fetchOutputInsight: jest.fn(() => Promise.resolve({ render: null, lastAttempt: null })),
}));

let capturedChartProps: ChartPanelProps | null = null;

jest.mock("./ChartPanel", () => ({
  ChartPanel: (props: ChartPanelProps) => {
    capturedChartProps = props;
    return <div data-testid="chart-panel" />;
  },
}));

jest.mock("../../pipelines/services/outputService", () => ({
  getOutputById: jest.fn(),
}));

jest.mock("../../sources/services/dataSourceService", () => ({
  fetchDatasetSchema: jest.fn(),
}));

const getOutputByIdMock = jest.mocked(getOutputByIdRequest);

beforeEach(() => {
  capturedChartProps = null;
  getOutputByIdMock.mockReset();
});

// HEL-512 — `ChartPanel` is now a `React.lazy` target inside `ChartRenderer` (design.md Decision
// 1); even with the `./ChartPanel` mock above resolving immediately, it mounts asynchronously
// behind a `Suspense` boundary. HEL-909 additionally means an output-kind panel's renderer choice
// (metric/chart/table/etc.) itself resolves asynchronously (`useOutputMeta`'s `GET
// /api/outputs/:id` fetch) — every chart assertion below awaits `settleChartMount(...)` (HEL-1599:
// the output-meta promise and the lazy module inside `act`, no 1 s `findBy*` deadline) and then
// queries synchronously; the other kinds await an equivalent async query.
describe("PanelContent — appearance forwarding", () => {
  it("forwards appearance prop to ChartPanel", async () => {
    const appearance = {
      background: "transparent",
      color: "inherit",
      transparency: 0,
      chart: {
        seriesColors: ["#ff0000"],
        legend: { show: true, position: "top" as const },
        tooltip: { enabled: true },
        axisLabels: {
          x: { show: true, label: "X" },
          y: { show: true, label: "Y" },
        },
      },
    };
    getOutputByIdMock.mockResolvedValue(makeOutput({ kind: "chart" }));
    const panel = makeOutputPanel({ appearance });
    renderWithStore(<PanelContent crossFilterMode="none" panel={panel} appearance={appearance} />);
    await settleChartMount(getOutputByIdMock);
    screen.getByTestId("chart-panel");
    expect(capturedChartProps?.appearance).toEqual(appearance);
  });

  it("forwards panel.appearance when no appearance prop is provided", async () => {
    getOutputByIdMock.mockResolvedValue(makeOutput({ kind: "chart" }));
    const panel = makeOutputPanel();
    renderWithStore(<PanelContent crossFilterMode="none" panel={panel} />);
    await settleChartMount(getOutputByIdMock);
    screen.getByTestId("chart-panel");
    expect(capturedChartProps?.appearance).toEqual(panel.appearance);
  });
});

describe("PanelContent — output kind dispatch", () => {
  it("renders the metric placeholder for output kind metric", async () => {
    getOutputByIdMock.mockResolvedValue(makeOutput({ kind: "metric" }));
    renderWithStore(<PanelContent crossFilterMode="none" panel={makeOutputPanel()} />);
    await settleMocks(getOutputByIdMock);
    expect(screen.getByText("--")).toBeInTheDocument();
  });

  it("renders an ECharts chart panel for output kind chart", async () => {
    getOutputByIdMock.mockResolvedValue(makeOutput({ kind: "chart" }));
    renderWithStore(<PanelContent crossFilterMode="none" panel={makeOutputPanel()} />);
    await settleChartMount(getOutputByIdMock);
    expect(screen.getByTestId("chart-panel")).toBeInTheDocument();
  });

  it("renders a table element for output kind table", async () => {
    getOutputByIdMock.mockResolvedValue(makeOutput({ kind: "table" }));
    const { container } = renderWithStore(
      <PanelContent
        crossFilterMode="none"
        panel={makeOutputPanel()}
        rawRows={[["1"]]}
        headers={["value"]}
      />,
    );
    await settleMocks(getOutputByIdMock);
    expect(screen.getByRole("table")).toBeInTheDocument();
    expect(container.querySelector("table")).toBeInTheDocument();
  });

  it("renders placeholder lines for type text (dashboard-native, not an output fetch)", () => {
    const { container } = render(<PanelContent crossFilterMode="none" panel={makeTextPanel()} />);
    const lines = container.querySelectorAll(".panel-content__text-line");
    expect(lines.length).toBeGreaterThan(0);
  });

  // HEL-1405 — GUARD (spec scenario "Placed markdown Output renders its literal content").
  it("renders the literal config.content of a placed markdown Output, ignoring a legacy fieldMapping", async () => {
    getOutputByIdMock.mockResolvedValue(
      makeOutput({
        kind: "markdown",
        config: { content: "# Literal heading", fieldMapping: { content: "region" } },
      }),
    );
    renderWithStore(
      <PanelContent
        crossFilterMode="none"
        panel={makeOutputPanel()}
        rawRows={[["Bound value"]]}
        headers={["region"]}
      />,
    );
    // Two stages: the output meta picks the renderer, then `MarkdownRenderer`'s own `React.lazy` loads.
    await settleMocks(getOutputByIdMock);
    await settleMocks(import("./MarkdownPanel"));
    expect(screen.getByTestId("markdown-content").textContent).toBe("# Literal heading");
    expect(screen.queryByText("Bound value")).toBeNull();
  });

  // HEL-1740 — a placed insight Output with no render shows the not-yet-rendered state (HEL-1744: as a status) and ignores the bound rows.
  it("shows 'Not yet rendered' for a placed insight Output and ignores its rows", async () => {
    getOutputByIdMock.mockResolvedValue(
      makeOutput({ kind: "insight", config: { preset: "delta" } }),
    );
    renderWithStore(
      <PanelContent
        crossFilterMode="none"
        panel={makeOutputPanel()}
        rawRows={[["Bound value"]]}
        headers={["region"]}
      />,
    );
    await settleMocks(getOutputByIdMock);
    expect(await screen.findByTestId("insight-not-rendered")).toHaveAttribute("role", "status");
    expect(screen.getByText("Not yet rendered")).toBeInTheDocument();
    expect(screen.queryByText("Bound value")).toBeNull();
  });
});

describe("PanelContent — loading state", () => {
  it("shows a kind-agnostic body skeleton (HEL-528 design.md D6), not a spinner", () => {
    const { container } = render(
      <PanelContent crossFilterMode="none" panel={makeOutputPanel()} isLoading={true} />,
    );
    expect(screen.getByLabelText("Loading data")).toBeInTheDocument();
    expect(container.querySelector(".panel-body-skeleton")).toBeInTheDocument();
    expect(container.querySelector(".ui-skeleton")).toBeInTheDocument();
    expect(container.querySelector(".ui-spinner")).not.toBeInTheDocument();
  });

  it("does not render metric content while loading", () => {
    render(<PanelContent crossFilterMode="none" panel={makeOutputPanel()} isLoading={true} />);
    expect(screen.queryByText("--")).not.toBeInTheDocument();
  });
});

describe("PanelContent — skeleton to content crossfade (HEL-1573)", () => {
  it("fades the loading skeleton into the body in place, hiding the outgoing skeleton from assistive tech", () => {
    const panel = makeOutputPanel();
    const { rerender } = render(
      <PanelContent crossFilterMode="none" panel={panel} isLoading={true} />,
    );
    expect(screen.getByLabelText("Loading data")).toBeInTheDocument();
    rerender(<PanelContent crossFilterMode="none" panel={panel} isLoading={false} noData={true} />);
    expect(screen.getByText("No data available")).toBeInTheDocument();
    const outgoing = screen.getByLabelText("Loading data", {
      selector: "[aria-label]",
    }).parentElement;
    expect(outgoing).toHaveAttribute("aria-hidden", "true");
    expect(outgoing).toHaveAttribute("inert");
  });
});

describe("PanelContent — error state", () => {
  it("shows the error message", () => {
    render(
      <PanelContent
        crossFilterMode="none"
        panel={makeOutputPanel()}
        error="Failed to load data."
      />,
    );
    expect(screen.getByText("Failed to load data.")).toBeInTheDocument();
  });

  it("does not render metric content when there is an error", () => {
    render(
      <PanelContent
        crossFilterMode="none"
        panel={makeOutputPanel()}
        error="Failed to load data."
      />,
    );
    expect(screen.queryByText("--")).not.toBeInTheDocument();
  });
});

// HEL-539 — the error state now renders InlineError variant="banner", with
// its own role="alert" (announced=false), Retry action, and kind-based icon.
describe("PanelContent — error state retry wiring (HEL-539)", () => {
  it("carries a single role=alert (announced=false, not doubled by the wrapper's own role)", () => {
    render(
      <PanelContent
        crossFilterMode="none"
        panel={makeOutputPanel()}
        error="Failed to load data."
      />,
    );
    expect(screen.getAllByRole("alert")).toHaveLength(1);
  });

  it("renders a Retry action invoking onRetry when errorKind is error (or unset)", () => {
    const onRetry = jest.fn();
    render(
      <PanelContent
        crossFilterMode="none"
        panel={makeOutputPanel()}
        error="Failed to load data."
        onRetry={onRetry}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it("renders no Retry action for a forbidden/not-found errorKind, even with onRetry passed", () => {
    const onRetry = jest.fn();
    render(
      <PanelContent
        crossFilterMode="none"
        panel={makeOutputPanel()}
        error="You don't have access to this panel's data."
        errorKind="forbidden"
        onRetry={onRetry}
      />,
    );
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it('retryVariant="icon-only" renders the compact icon-only Retry control', () => {
    const onRetry = jest.fn();
    render(
      <PanelContent
        crossFilterMode="none"
        panel={makeOutputPanel()}
        error="Failed to load data."
        onRetry={onRetry}
        retryVariant="icon-only"
      />,
    );
    const retryBtn = screen.getByRole("button", { name: "Retry" });
    fireEvent.click(retryBtn);
    expect(onRetry).toHaveBeenCalledTimes(1);
  });
});

describe("PanelContent — no-data state", () => {
  it("shows the no-data message", () => {
    render(<PanelContent crossFilterMode="none" panel={makeOutputPanel()} noData={true} />);
    expect(screen.getByText("No data available")).toBeInTheDocument();
  });
});

describe("PanelContent — chart forwards all props to ChartPanel", () => {
  it("forwards fieldMapping, rawRows, and headers to ChartPanel", async () => {
    const fieldMapping = { xAxis: "date", yAxis: "price" };
    const rawRows = [["2024-01-01", "100"]];
    const headers = ["date", "price"];
    getOutputByIdMock.mockResolvedValue(makeOutput({ kind: "chart", config: { fieldMapping } }));
    renderWithStore(
      <PanelContent
        crossFilterMode="none"
        panel={makeOutputPanel()}
        rawRows={rawRows}
        headers={headers}
      />,
    );
    await settleChartMount(getOutputByIdMock);
    screen.getByTestId("chart-panel");
    expect(capturedChartProps?.fieldMapping).toEqual(fieldMapping);
    expect(capturedChartProps?.rawRows).toEqual(rawRows);
    expect(capturedChartProps?.headers).toEqual(headers);
  });

  it("forwards an empty fieldMapping object to ChartPanel when the Output config has none", async () => {
    getOutputByIdMock.mockResolvedValue(makeOutput({ kind: "chart" }));
    renderWithStore(<PanelContent crossFilterMode="none" panel={makeOutputPanel()} />);
    await settleChartMount(getOutputByIdMock);
    screen.getByTestId("chart-panel");
    expect(capturedChartProps?.fieldMapping).toEqual({});
  });

  // HEL-301 — compact threads through to ChartPanel so the phone stack can
  // hide the legend / shrink axis labels (W5).
  it("forwards compact=true to ChartPanel", async () => {
    getOutputByIdMock.mockResolvedValue(makeOutput({ kind: "chart" }));
    renderWithStore(<PanelContent crossFilterMode="none" panel={makeOutputPanel()} compact />);
    await settleChartMount(getOutputByIdMock);
    screen.getByTestId("chart-panel");
    expect(capturedChartProps?.compact).toBe(true);
  });

  it("leaves compact undefined for the desktop grid (no compact prop passed)", async () => {
    getOutputByIdMock.mockResolvedValue(makeOutput({ kind: "chart" }));
    renderWithStore(<PanelContent crossFilterMode="none" panel={makeOutputPanel()} />);
    await settleChartMount(getOutputByIdMock);
    screen.getByTestId("chart-panel");
    expect(capturedChartProps?.compact).toBeUndefined();
  });
});
