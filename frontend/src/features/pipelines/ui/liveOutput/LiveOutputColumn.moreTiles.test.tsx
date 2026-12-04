import { screen, waitFor } from "@testing-library/react";
import { renderWithStore } from "../../../../test/renderWithStore";
import { makeHistory } from "../../../panels/history/historyFixtures";
import { resetHistoryCache } from "../../../panels/history/outputHistoryCache";
import * as historyService from "../../../panels/history/outputHistoryService";
import { int, type Frame } from "../../evaluator";
import * as outputService from "../../services/outputService";
import type { DraftStepView } from "../../state/draftStepView";
import type { SampleState } from "../../state/liveOutput/liveOutputSource";
import type { Output } from "../../types/output";
import type { usePipelineDraftPresentation } from "../../hooks/usePipelineDraftPresentation";
import type { PipelinePageState } from "../spine/PipelineSpineLayout";
import { clearSavedOutputRows } from "../../hooks/useSavedOutputRows";
import { makeOutput as output, PickHolder } from "./liveOutputTestHarness";
import {
  mockBodyRenders,
  BASE,
  DRAFT,
  view,
  findValue,
  getValue,
} from "../../test/LiveOutputColumnFixtures";

jest.mock("../../../panels/history/outputHistoryService", () =>
  require("../../test/LiveOutputColumnMockFactories").outputHistoryServiceMock(),
);
jest.mock("../../services/outputService", () =>
  require("../../test/LiveOutputColumnMockFactories").outputServiceMock(),
);
jest.mock("./LiveOutputBody", () => {
  const actual = jest.requireActual("./LiveOutputBody");
  const { createElement, memo } = jest.requireActual("react");
  return {
    ...actual,
    LiveOutputBody: memo((props: object) => {
      mockBodyRenders.count += 1;
      return createElement(actual.LiveOutputBody, props);
    }),
  };
});
let sampleState: SampleState = "ready";
const sampleStateCalls = jest.fn();
jest.mock("../../hooks/useLiveSampleState", () => ({
  useLiveSampleState: () => {
    sampleStateCalls();
    return sampleState;
  },
}));

const fetchHistory = jest.mocked(historyService.fetchOutputHistory);
const getOutputRows = jest.mocked(outputService.getOutputRows);

interface Setup {
  outputs?: Output[];
  hasDraft?: boolean;
  views?: Map<string, DraftStepView> | null;
  truncated?: boolean;
  runStatus?: string | null;
  selectedStepId?: string | null;
  canEdit?: boolean;
}

function parts(setup: Setup = {}) {
  const outputs = setup.outputs ?? [output({})];
  const page = {
    id: "p1",
    roots: [],
    allOutputs: outputs,
    draftOutputs: outputs,
    runStatus: setup.runStatus ?? null,
    runIsDry: false,
    canEdit: setup.canEdit ?? true,
  } as unknown as PipelinePageState;
  const presentation = {
    hasDraft: setup.hasDraft ?? false,
    frames: {
      views: setup.views ?? null,
      baseRows: new Map([["s1", BASE]]),
      rootRows: new Map(),
      sampleTruncated: setup.truncated ?? false,
    },
  } as unknown as ReturnType<typeof usePipelineDraftPresentation>;
  return { page, presentation, selectedStepId: setup.selectedStepId ?? "s1" };
}
const column = (setup?: Setup) => <PickHolder {...parts(setup)} />;

beforeEach(() => {
  resetHistoryCache();
  clearSavedOutputRows();
  sampleStateCalls.mockClear();
  mockBodyRenders.count = 0;
  sampleState = "ready";
  fetchHistory.mockReset();
  getOutputRows.mockReset();
  fetchHistory.mockResolvedValue(
    makeHistory({
      compare: null,
      current: { capturedAt: "2026-10-05T10:00:00Z", rowCount: 5, value: 999 },
    }),
  );
});

describe("LiveOutputColumn", () => {
  describe("while a newer draft frame is settling", () => {
    const NEXT: Frame = [{ date: "d", amount: int(5) }];
    const liveColumn = (rows: Frame) =>
      column({ hasDraft: true, views: new Map([["s1", view({ rows, count: rows.length })]]) });

    it("shows 'updating' on the previous frame from the edit until the newer frame renders, then 'live'", async () => {
      const { rerender } = renderWithStore(liveColumn(DRAFT));
      expect(await screen.findByLabelText("Output is live")).toBeInTheDocument();

      rerender(liveColumn(NEXT));

      expect(screen.getByLabelText("Output is updating")).toBeInTheDocument();
      expect(screen.queryByLabelText("Output is live")).not.toBeInTheDocument();
      expect(getValue("30")).toBeInTheDocument();
      expect(await screen.findByLabelText("Output is live")).toBeInTheDocument();
      expect(getValue("5")).toBeInTheDocument();
    });

    it("never shows 'updating' for a re-render that leaves the Output's frame alone", async () => {
      const { rerender } = renderWithStore(liveColumn(DRAFT));
      expect(await screen.findByLabelText("Output is live")).toBeInTheDocument();

      rerender(liveColumn(DRAFT));
      rerender(column({ hasDraft: true, runStatus: "running", views: new Map([["s1", view()]]) }));

      expect(screen.queryByLabelText("Output is updating")).not.toBeInTheDocument();
      expect(screen.getByLabelText("Output is live")).toBeInTheDocument();
    });

    it("does not re-render the body when the burst starts, only when the newer frame renders", async () => {
      const { rerender } = renderWithStore(liveColumn(DRAFT));
      expect(await screen.findByLabelText("Output is live")).toBeInTheDocument();
      const before = mockBodyRenders.count;

      rerender(liveColumn(NEXT));

      expect(screen.getByLabelText("Output is updating")).toBeInTheDocument();
      expect(mockBodyRenders.count).toBe(before);
      await waitFor(() => expect(mockBodyRenders.count).toBeGreaterThan(before));
    });
  });

  // HEL-1705 E: a plain chart's second tile.
  const plainChart = (over: Partial<Output["config"]> = {}) =>
    output({
      kind: "chart",
      config: { chartType: "line", fieldMapping: { xAxis: "date", yAxis: "amount" }, ...over },
    });

  it("shows a LATEST <Y> tile for a plain line chart, from the last plotted point (HEL-1705)", async () => {
    renderWithStore(column({ outputs: [plainChart()] }));
    expect(await screen.findByText("LATEST AMOUNT")).toBeInTheDocument();
    expect(screen.getByText("Rows out")).toBeInTheDocument();
    expect(screen.getByText("LATEST AMOUNT").nextElementSibling).toHaveTextContent("30");
  });

  it("shows only the rows tile for an unaggregated pie chart (HEL-1705)", async () => {
    renderWithStore(column({ outputs: [plainChart({ chartType: "pie" })] }));
    expect(await screen.findByText("Rows out")).toBeInTheDocument();
    expect(screen.queryByText(/^LATEST /)).not.toBeInTheDocument();
  });

  // HEL-1705 D: an Output that is not the selected step is current as soon as its rows line arrives.
  it("renders an unfocused server-resolved Output live, with no select-this-step note, once its rows arrive", async () => {
    renderWithStore(
      column({
        hasDraft: true,
        selectedStepId: "s1",
        outputs: [output({ nodeStepId: "s9" })],
        views: new Map([["s9", view()]]),
      }),
    );
    expect(await screen.findByLabelText("Output is live")).toBeInTheDocument();
    expect(screen.queryByText("Select this step to update it")).not.toBeInTheDocument();
  });
});

describe("LiveOutputColumn with an Output the draft created (HEL-1733 D10)", () => {
  const created = output({ id: "draft-abc12345", name: "New one", nodeStepId: "s1" });

  it("renders it from its node's draft rows, with the live marker, and requests nothing by its client id", async () => {
    renderWithStore(
      column({ outputs: [created], hasDraft: true, views: new Map([["s1", view()]]) }),
    );
    expect(await findValue("30")).toBeInTheDocument();
    expect(await screen.findByLabelText("Output is live")).toBeInTheDocument();
    expect(getOutputRows).not.toHaveBeenCalled();
    expect(fetchHistory).not.toHaveBeenCalled();
  });

  it("even when its node cannot be previewed it never reads saved rows or history for the client id", async () => {
    renderWithStore(
      column({
        outputs: [created],
        hasDraft: true,
        views: new Map([["s1", view({ status: "notPreviewed", rows: null })]]),
      }),
    );
    await screen.findByText("Not previewed (AI step): showing the last run's data.");
    expect(getOutputRows).not.toHaveBeenCalled();
    expect(fetchHistory).not.toHaveBeenCalled();
  });
});
