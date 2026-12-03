import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import {
  analyzePipeline,
  fetchRunHistory,
  getPipelineById,
  getPipelineSchedule,
  getPipelineStepCatalog,
  getPipelineSteps,
  runPipeline,
} from "../services/pipelineService";
import { fetchSources } from "../../sources/services/dataSourceService";
import type { PipelineRunRecord, PipelineSummary } from "../types/pipelineStep";
import {
  run,
  deferred,
  makeStore,
  renderPage,
  openRunHistory,
} from "../test/PipelineDetailPageRunHistoryHelpers";

// HEL-1600 -- stands in for GET /api/pipelines/:id/outputs, which this test reaches but does not exercise
// (the network guard fails an unmocked request); rejects (a plain Error) in place of the AxiosError network failure.
jest.mock("../services/outputService", () => ({
  ...jest.requireActual("../services/outputService"),
  listOutputs: jest.fn(() =>
    Promise.reject(new Error("listOutputs: unmocked request stubbed (HEL-1600)")),
  ),
}));

jest.mock("../../sources/services/dataSourceService", () => ({
  ...jest.requireActual("../../sources/services/dataSourceService"),
  fetchSources: jest.fn(),
  fetchSourceSample: jest.fn().mockResolvedValue({
    rows: [],
    capturedAt: "2026-10-16T12:00:00Z",
    sourceRowCount: 0,
    truncated: false,
    live: false,
  }),
}));

jest.mock("../services/pipelineService", () => ({
  fetchPipelines: jest.fn(),
  fetchRunHistory: jest.fn(),
  getPipelineById: jest.fn(),
  getPipelineSteps: jest.fn(),
  analyzePipeline: jest.fn(),
  getPipelineSchedule: jest.fn(),
  getPipelineStepCatalog: jest.fn(),
  getPipelineShapeCatalog: jest.fn(),
  runPipeline: jest.fn(),
}));

const fetchRunHistoryMock = jest.mocked(fetchRunHistory);

// Every scenario mounts the full detail page (one or two times, some under StrictMode) against a
// real store; on a CPU-contended full-suite run that outgrows jest's 5 s default, which is a
// harness budget, not a behaviour under test.
jest.setTimeout(30_000);

function summary(id: string): PipelineSummary {
  return {
    id,
    name: `Pipeline ${id}`,
    roots: [{ id: `root-${id}`, dataSourceId: "src-1", dataSourceName: "Orders" }],
    lastRunStatus: id === "pipe-t" ? "succeeded" : null,
    lastRunAt: id === "pipe-t" ? "2026-05-01T10:00:00Z" : null,
    lastRunRowCount: id === "pipe-t" ? 1000 : null,
    lastRunTruncated: id === "pipe-t",
  };
}

async function pageReady(id: string) {
  await screen.findByRole("heading", { name: new RegExp(`Pipeline ${id}`) }).catch(() => undefined);
  await waitFor(() => expect(jest.mocked(getPipelineById)).toHaveBeenCalledWith(id));
  await screen.findByRole("button", { name: "Pipeline actions" });
}

describe("PipelineDetailPage — on-demand run history (HEL-1354)", () => {
  beforeAll(() => {
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
    });
  });

  beforeEach(() => {
    jest.mocked(getPipelineById).mockImplementation(async (id: string) => summary(id));
    jest.mocked(getPipelineSteps).mockResolvedValue([]);
    jest.mocked(getPipelineSchedule).mockRejectedValue({
      isAxiosError: true,
      response: { status: 404 },
    });
    jest.mocked(getPipelineStepCatalog).mockResolvedValue({ groups: [], steps: [] });
    jest.mocked(analyzePipeline).mockResolvedValue({
      id: "pipe-x",
      name: "x",
      sourceSchemas: [],
      steps: [],
      costVerdict: { autoRunnable: true, stepCount: 0, reasons: [], canRun: true },
      callerRole: "owner",
      warnings: [],
    });
    jest.mocked(runPipeline).mockResolvedValue({
      rowCount: 0,
      rows: [],
      stepRowCounts: {},
      sourceRowCount: 0,
    });
    fetchRunHistoryMock.mockReset();
    fetchRunHistoryMock.mockResolvedValue([]);
    jest.mocked(fetchSources).mockResolvedValue([]);
  });
  afterEach(() => jest.clearAllMocks());

  it("a run finishing while the modal's fetch is in flight still forces a refresh, and the later fetch wins", async () => {
    const store = makeStore();
    const modalFetch = deferred<PipelineRunRecord[]>();
    fetchRunHistoryMock
      .mockReturnValueOnce(modalFetch.promise)
      .mockResolvedValueOnce([run("after-run", 123)]);
    renderPage(store, "pipe-a");
    await pageReady("pipe-a");
    openRunHistory();
    await screen.findByText("Loading run history…");
    expect(fetchRunHistoryMock).toHaveBeenCalledTimes(1);

    // The page starts a run; its post-run refresh is forced, so the in-flight fetch cannot swallow it.
    fireEvent.click(screen.getByRole("button", { name: "Run pipeline" }));
    await waitFor(() => expect(fetchRunHistoryMock).toHaveBeenCalledTimes(2));
    expect(await screen.findByText("123 rows")).toBeInTheDocument();

    // The earlier (stale) response lands LAST and must not overwrite the newer list.
    await act(async () => modalFetch.resolve([run("stale", 7)]));
    expect(screen.getByText("123 rows")).toBeInTheDocument();
    expect(screen.queryByText("7 rows")).not.toBeInTheDocument();
  });

  it("a StrictMode open issues exactly one data-sources GET (the dev-only double-invoke is deduped)", async () => {
    const store = makeStore();
    renderPage(store, "pipe-a", true);
    await pageReady("pipe-a");
    await waitFor(() => expect(jest.mocked(fetchSources)).toHaveBeenCalled());
    expect(jest.mocked(fetchSources)).toHaveBeenCalledTimes(1);
  });
});
