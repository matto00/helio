import { render, screen } from "@testing-library/react";
import { renderWithStore } from "../../../test/renderWithStore";
import { testUser } from "../../../test/tabsTestStore";
import { settleChartMount, settleMocks } from "../../../test/settleChartMount";
import { PanelContent } from "./PanelContent";
import type { ChartPanelProps } from "./ChartPanel";
import { makeFormPanel, makeOutputPanel, makeTextPanel } from "../../../test/panelFixtures";
import { getOutputById as getOutputByIdRequest } from "../../pipelines/services/outputService";
import { fetchDatasetSchema as fetchDatasetSchemaRequest } from "../../sources/services/dataSourceService";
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

// eslint-disable-next-line @typescript-eslint/no-unused-vars -- repeated from PanelContent.test.tsx: the ChartPanel mock below assigns it, only that part reads it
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

const fetchDatasetSchemaMock = jest.mocked(fetchDatasetSchemaRequest);

beforeEach(() => {
  capturedChartProps = null;
  getOutputByIdMock.mockReset();
});

// HEL-323 — the chart annotation may be static (`config.annotation`) or bound
// (`data.annotation`); with the Output model, the static Output-config
// annotation always wins per PanelContent's literal-wins resolution.
describe("PanelContent — chart annotation resolution (HEL-323)", () => {
  it("renders the static config.annotation when set", async () => {
    getOutputByIdMock.mockResolvedValue(
      makeOutput({ kind: "chart", config: { annotation: "Fixed note" } }),
    );
    const { container } = renderWithStore(
      <PanelContent crossFilterMode="none" panel={makeOutputPanel()} />,
    );
    await settleChartMount(getOutputByIdMock);
    screen.getByTestId("chart-panel");
    expect(container.querySelector(".chart-panel__annotation")).toHaveTextContent("Fixed note");
  });

  it("renders no annotation element when none is set", async () => {
    getOutputByIdMock.mockResolvedValue(makeOutput({ kind: "chart" }));
    const { container } = renderWithStore(
      <PanelContent crossFilterMode="none" panel={makeOutputPanel()} />,
    );
    await settleChartMount(getOutputByIdMock);
    screen.getByTestId("chart-panel");
    expect(container.querySelector(".chart-panel__annotation")).not.toBeInTheDocument();
  });
});

describe("PanelContent — live table data", () => {
  it("renders live rows and headers", async () => {
    getOutputByIdMock.mockResolvedValue(makeOutput({ kind: "table" }));
    const { container } = renderWithStore(
      <PanelContent
        crossFilterMode="none"
        panel={makeOutputPanel()}
        rawRows={[
          ["1000", "North"],
          ["2000", "South"],
        ]}
        headers={["Revenue", "Region"]}
      />,
    );
    await settleMocks(getOutputByIdMock);
    expect(screen.getByText("Revenue")).toBeInTheDocument();
    expect(screen.getByText("North")).toBeInTheDocument();
    expect(screen.getByText("2000")).toBeInTheDocument();
    const rows = container.querySelectorAll("tbody tr");
    expect(rows.length).toBe(2);
  });
});

// HEL-909: the metric trend indicator (`MetricRenderer`'s `data.trend`) has
// no surviving Output-config source — `MetricOutputConfig` carries no
// `trend` field and `OutputPanelContent` computes its metric `data` from
// the fetched Output's config + rows, never from a passed-through `data`
// prop. A genuine capability drop, not a rename — the prior describe block
// asserting trend rendering via a directly-passed `data` prop tested a path
// no output-kind panel can reach any more; deleted rather than rewritten.

// HEL-1466 — a text panel has no data binding: it renders only its own literal `config.content`.
// The former bound `data.content` path was dead (`usePanelData` always returns `data: null`) and
// removed; the tests asserting it ("displays the bound content", "bound data.content takes
// precedence") were deleted rather than rewritten.
describe("PanelContent — text panel literal content", () => {
  it("renders literal config.content for a Text panel (no data prop)", () => {
    const { container } = render(
      <PanelContent
        crossFilterMode="none"
        panel={makeTextPanel({ config: { content: "Static fallback text" } })}
      />,
    );
    const liveEl = container.querySelector(".panel-content__text-live");
    expect(liveEl).toBeInTheDocument();
    expect(liveEl).toHaveTextContent("Static fallback text");
  });

  it("renders only config.content, never a non-null data.content, for a Text panel", () => {
    const { container } = render(
      <PanelContent
        crossFilterMode="none"
        panel={makeTextPanel({ config: { content: "LITERAL" } })}
        data={{ content: "BOUND" }}
      />,
    );
    const liveEl = container.querySelector(".panel-content__text-live");
    expect(liveEl).toHaveTextContent("LITERAL");
    expect(screen.queryByText("BOUND")).not.toBeInTheDocument();
    expect(container).not.toHaveTextContent("BOUND");
  });
});

// HEL-1083 design.md D10/C10 — `PanelContent`'s dispatcher is an if-chain,
// not a switch, so adding `form` to `PanelKind` does NOT fail `tsc`. This
// is the only guard that proves a `form` panel gets its own neutral
// placeholder rather than silently falling through to `MetricRenderer`
// beneath the "union is closed" comment — deleting the `isFormPanel` branch
// added by task 3.4 must turn this test red (task 4.10's mutation).
describe("PanelContent — form kind (HEL-1083)", () => {
  it("renders the unconfigured placeholder, never MetricRenderer, for a form panel", () => {
    const { container } = render(<PanelContent crossFilterMode="none" panel={makeFormPanel()} />);
    expect(screen.getByRole("status")).toHaveTextContent("Form not configured");
    expect(container.querySelector(".panel-content--metric")).not.toBeInTheDocument();
  });

  // HEL-1085 task 4.6 — a configured form panel dispatches to `FormRenderer`, never
  // `MetricRenderer`, proving the `form` branch is doing real dispatch work, not just
  // rendering the shared empty-state shape.
  it("dispatches a configured form panel to FormRenderer, never MetricRenderer", async () => {
    fetchDatasetSchemaMock.mockResolvedValueOnce({
      fields: [{ name: "note", type: "string", required: false }],
    });
    const panel = makeFormPanel({
      config: { fields: [{ sourceField: "note", control: "text", label: "Note" }] },
    });
    const { container } = renderWithStore(<PanelContent crossFilterMode="none" panel={panel} />, {
      auth: { currentUser: testUser(undefined, panel.ownerId) },
    });

    await settleMocks(fetchDatasetSchemaMock);
    screen.getByRole("form", { name: panel.title });
    expect(container.querySelector(".panel-content--metric")).not.toBeInTheDocument();
  });
});
