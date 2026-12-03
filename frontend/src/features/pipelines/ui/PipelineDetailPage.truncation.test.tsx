import { fireEvent, screen, waitFor } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import { stubDialogMethods } from "./pipelineMobileTestKit";
import {
  runPipeline,
  fetchRunHistory,
  getPipelineById,
  getPipelineSteps,
  updatePipeline,
  updatePipelineStep,
  createPipelineStep,
  deletePipelineStep,
  analyzePipeline,
  getPipelineSchedule,
  getPipelineStepCatalog,
} from "../services/pipelineService";
import type { PipelineRunRecord } from "../types/pipelineStep";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
  makeStore,
  renderDetailPage,
  openRunHistory,
} from "../test/PipelineDetailPageFixtures";

jest.mock("../services/pipelineService", () =>
  require("../test/PipelineDetailPageMockFactories").pipelineServiceMock(),
);

const runPipelineMock = jest.mocked(runPipeline);
const fetchRunHistoryMock = jest.mocked(fetchRunHistory);
const getPipelineByIdMock = jest.mocked(getPipelineById);
const getPipelineStepsMock = jest.mocked(getPipelineSteps);
const updatePipelineMock = jest.mocked(updatePipeline);
const updatePipelineStepMock = jest.mocked(updatePipelineStep);
const createPipelineStepMock = jest.mocked(createPipelineStep);
const deletePipelineStepMock = jest.mocked(deletePipelineStep);
const analyzePipelineMock = jest.mocked(analyzePipeline);
const getPipelineScheduleMock = jest.mocked(getPipelineSchedule);
const getPipelineStepCatalogMock = jest.mocked(getPipelineStepCatalog);

// Default across the whole file: no schedule set (404), mirroring the common
// case — individual tests override with mockResolvedValueOnce/mockRejectedValueOnce.
getPipelineScheduleMock.mockRejectedValue(axiosError(404));
getPipelineStepCatalogMock.mockResolvedValue(stepCatalogFixture);

// The page tests assert the phone layout (HEL-1582: header, Steps / Preview / Runs tabs, step list and sheet, floating
// run pills) and layout-independent page logic reached through its DOM; jsdom has no `matchMedia`, so stub the phone
// shell. The desktop step spine has its own tests (`PipelineDetailPage.spine*.test.tsx`).
let restorePhoneShell: () => void = () => {};
beforeEach(() => {
  restorePhoneShell = installPhoneShell();
});
afterEach(() => {
  restorePhoneShell();
});

describe("PipelineDetailPage", () => {
  beforeAll(() => {
    // jsdom doesn't implement HTMLDialogElement.showModal — stub it for the run-history modal and the step sheet.
    stubDialogMethods();
  });

  beforeEach(() => {
    runPipelineMock.mockResolvedValue({
      rowCount: 0,
      rows: [],
      stepRowCounts: {},
      sourceRowCount: 0,
    });
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    getPipelineStepsMock.mockResolvedValue([]);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
    deletePipelineStepMock.mockResolvedValue(undefined);
    updatePipelineMock.mockResolvedValue(defaultPipeline);
    updatePipelineStepMock.mockResolvedValue({
      id: "step-1",
      pipelineId: "pipe-1",
      position: 0,
      type: "select",
      config: { fields: [] },
      createdAt: "",
      updatedAt: "",
    });
    createPipelineStepMock.mockResolvedValue({
      id: "step-uuid-new",
      pipelineId: "pipe-1",
      position: 0,
      type: "select",
      config: { fields: [] },
      createdAt: "",
      updatedAt: "",
    });
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("does not render the truncation warning banner after a complete (non-truncated) run", () => {
    const store = makeStore([], {
      runSourceTruncated: false,
      runTruncationNotice: null,
    });
    renderDetailPage("pipe-1", store);

    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  // HEL-873 (design.md task 5.3, spec "A truncated run is still identifiable after a reload"):
  // with EMPTY Redux run state (no `runSourceTruncated`/`runTruncationNotice` from a live run in
  // THIS session — a fresh page load), the banner and the footer's partial marker must still
  // render from the PERSISTED signal (`currentPipeline.lastRunTruncated` + the most recent
  // `run-history` record's `truncation.notice`).
  it("renders the persisted truncation banner and footer marker after a reload with empty Redux run state", async () => {
    const persistedNotice =
      'Source "big-source" truncated: this run read the first 1000 rows returned, out of 3303 ' +
      "available, because of the 1000-row run cap.";
    const truncatedPipeline = {
      ...defaultPipeline,
      lastRunStatus: "succeeded" as const,
      lastRunAt: "2026-05-01T10:00:00Z",
      lastRunRowCount: 1000,
      lastRunTruncated: true,
    };
    // HEL-1354: the banner's history is fetched by the boot chain off THIS open's own pipeline
    // response (`lastRunTruncated === true`), so it is mocked at the service, never seeded.
    getPipelineByIdMock.mockResolvedValue(truncatedPipeline);
    fetchRunHistoryMock.mockResolvedValue([
      {
        id: "run-1",
        pipelineId: "pipe-1",
        status: "succeeded",
        startedAt: "2026-05-01T09:59:00Z",
        completedAt: "2026-05-01T10:00:00Z",
        rowCount: 1000,
        errorLog: null,
        triggerSource: "manual",
        assertions: { passed: 0, warnFailed: 0, errorFailed: 0, failures: [] },
        truncation: {
          truncated: true,
          primaryAvailableRowCount: 3303,
          reads: [{ dataSourceName: "big-source", rowsRead: 1000, availableRowCount: 3303 }],
          notice: persistedNotice,
        },
      },
    ]);
    const store = makeStore([], {
      // No live run state -- exactly what a fresh page load looks like.
      runSourceTruncated: false,
      runTruncationNotice: null,
      currentPipeline: truncatedPipeline,
    });
    renderDetailPage("pipe-1", store);

    // The banner renders the recomposed, persisted notice.
    expect(await screen.findByRole("alert")).toHaveTextContent("truncated");
    // The footer's rows-written figure is marked partial.
    expect(screen.getAllByText(/Partial/).length).toBeGreaterThan(0);
    // Exactly one history GET for this page open.
    expect(fetchRunHistoryMock).toHaveBeenCalledTimes(1);
  });

  it("renders no truncation banner or marker for a not-recorded pipeline (lastRunTruncated absent)", () => {
    const store = makeStore([], {
      runSourceTruncated: false,
      runTruncationNotice: null,
      currentPipeline: {
        ...defaultPipeline,
        lastRunStatus: "succeeded",
        lastRunAt: "2026-05-01T10:00:00Z",
        lastRunRowCount: 500,
        lastRunTruncated: undefined,
      },
    });
    renderDetailPage("pipe-1", store);

    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(screen.queryByText(/Partial/)).not.toBeInTheDocument();
  });

  it("status indicator is absent when runStatus is null", () => {
    renderDetailPage();
    expect(screen.queryByLabelText(/Run status/)).not.toBeInTheDocument();
  });

  it("the Runs tab is reachable and says so when there are no runs yet", async () => {
    // The phone has no Run history menu item: the Runs tab is the way in, and it must still render (not be
    // conditionally hidden) when the pipeline has zero runs.
    renderDetailPage();
    expect(screen.getByRole("tab", { name: "Runs" })).toBeInTheDocument();
    openRunHistory();
    expect(await screen.findByText("No runs recorded yet")).toBeInTheDocument();
  });

  it("the Runs tab shows the runs fetched when it is opened", async () => {
    const run: PipelineRunRecord = {
      id: "run-1",
      pipelineId: "pipe-1",
      status: "succeeded",
      startedAt: "2026-05-01T10:00:00Z",
      completedAt: "2026-05-01T10:01:00Z",
      rowCount: 42,
      errorLog: null,
      triggerSource: "manual",
      assertions: { passed: 0, warnFailed: 0, errorFailed: 0, failures: [] },
    };
    // HEL-1354: run history is fetched when the Runs tab is opened (not seeded into the store).
    fetchRunHistoryMock.mockResolvedValue([run]);
    renderDetailPage("pipe-1");
    openRunHistory();
    await waitFor(() => expect(screen.queryByText("Loading run history…")).not.toBeInTheDocument());
    expect(screen.getByText("42 rows")).toBeInTheDocument();
  });

  it("the Runs tab shows a Manual badge for a manual run", async () => {
    const run: PipelineRunRecord = {
      id: "run-manual-1",
      pipelineId: "pipe-1",
      status: "succeeded",
      startedAt: "2026-05-01T10:00:00Z",
      completedAt: "2026-05-01T10:01:00Z",
      rowCount: 10,
      errorLog: null,
      triggerSource: "manual",
      assertions: { passed: 0, warnFailed: 0, errorFailed: 0, failures: [] },
    };
    // HEL-1354: run history is fetched when the Runs tab is opened (not seeded into the store).
    fetchRunHistoryMock.mockResolvedValue([run]);
    renderDetailPage("pipe-1");
    openRunHistory();
    await waitFor(() => expect(screen.queryByText("Loading run history…")).not.toBeInTheDocument());
    expect(screen.getByText("Manual")).toBeInTheDocument();
  });

  it("the Runs tab shows a Scheduled badge for a scheduled run", async () => {
    const run: PipelineRunRecord = {
      id: "run-scheduled-1",
      pipelineId: "pipe-1",
      status: "succeeded",
      startedAt: "2026-05-01T10:00:00Z",
      completedAt: "2026-05-01T10:01:00Z",
      rowCount: 10,
      errorLog: null,
      triggerSource: "scheduled",
      assertions: { passed: 0, warnFailed: 0, errorFailed: 0, failures: [] },
    };
    // HEL-1354: run history is fetched when the Runs tab is opened (not seeded into the store).
    fetchRunHistoryMock.mockResolvedValue([run]);
    renderDetailPage("pipe-1");
    openRunHistory();
    await waitFor(() => expect(screen.queryByText("Loading run history…")).not.toBeInTheDocument());
    expect(screen.getByText("Scheduled")).toBeInTheDocument();
  });

  it("failed run shows a Show log toggle in the Runs tab", async () => {
    const run: PipelineRunRecord = {
      id: "run-2",
      pipelineId: "pipe-1",
      status: "failed",
      startedAt: "2026-05-01T11:00:00Z",
      completedAt: "2026-05-01T11:00:05Z",
      rowCount: null,
      errorLog: "out of memory error",
      triggerSource: "scheduled",
      assertions: { passed: 0, warnFailed: 0, errorFailed: 0, failures: [] },
    };
    // HEL-1354: run history is fetched when the Runs tab is opened (not seeded into the store).
    fetchRunHistoryMock.mockResolvedValue([run]);
    renderDetailPage("pipe-1");
    openRunHistory();
    await waitFor(() => expect(screen.queryByText("Loading run history…")).not.toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "Show log" }));
    expect(screen.getByText("out of memory error")).toBeInTheDocument();
  });

  it("does not fetch run history on mount when nothing on first paint needs it", async () => {
    renderDetailPage("pipe-1");
    await waitFor(() => expect(getPipelineByIdMock).toHaveBeenCalledWith("pipe-1"));
    // Let the pipeline response (and the chain that would key off it) settle.
    await waitFor(() => expect(screen.getByText("Run pipeline")).toBeInTheDocument());
    expect(fetchRunHistoryMock).not.toHaveBeenCalled();
  });

  it("meta bar is absent when currentPipeline.lastRunAt is null", () => {
    // defaultPipeline has lastRunAt: null
    renderDetailPage();
    expect(screen.queryByLabelText("Last run metadata")).not.toBeInTheDocument();
  });

  it("meta bar is visible when currentPipeline.lastRunAt is non-null", () => {
    const store = makeStore([], {
      currentPipeline: {
        id: "pipe-1",
        name: "Test Pipeline",
        roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Test Source" }],
        lastRunStatus: "succeeded",
        lastRunAt: "2026-05-01T10:00:00Z",
        lastRunRowCount: 42,
      },
      currentPipelineStatus: "succeeded",
    });
    renderDetailPage("pipe-1", store);
    expect(screen.getByLabelText("Last run metadata")).toBeInTheDocument();
  });

  it("meta bar shows row count when lastRunRowCount is non-null", () => {
    const store = makeStore([], {
      currentPipeline: {
        id: "pipe-1",
        name: "Test Pipeline",
        roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Test Source" }],
        lastRunStatus: "succeeded",
        lastRunAt: "2026-05-01T10:00:00Z",
        lastRunRowCount: 5678,
      },
      currentPipelineStatus: "succeeded",
    });
    renderDetailPage("pipe-1", store);
    expect(screen.getByText(/5,678 rows written/)).toBeInTheDocument();
  });
});
