import { fireEvent, screen, waitFor } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import {
  runPipeline,
  fetchRunHistory,
  getPipelineById,
  getPipelineSteps,
  updatePipeline,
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

// ── HEL-197: Dry-run button and badge ────────────────────────────────────────

describe("PipelineDetailPage dry-run (HEL-197)", () => {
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
    updatePipelineMock.mockResolvedValue(defaultPipeline);
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("renders a 'Dry run' button in the footer", async () => {
    renderDetailPage("pipe-1");
    expect(await screen.findByRole("button", { name: "Dry run" })).toBeInTheDocument();
  });

  it("clicking Dry run dispatches submitPipelineRun with ?dry=true", async () => {
    renderDetailPage("pipe-1");

    fireEvent.click(await screen.findByRole("button", { name: "Dry run" }));

    await waitFor(() => {
      expect(runPipelineMock).toHaveBeenCalledWith("pipe-1", true);
    });
  });

  it("Dry run button is disabled when runStatus is queued", async () => {
    const store = makeStore([], { runStatus: "queued", runId: "run-1" });
    renderDetailPage("pipe-1", store);
    expect(await screen.findByRole("button", { name: "Dry run" })).toBeDisabled();
  });

  it("Dry run button is disabled when runStatus is running", async () => {
    const store = makeStore([], { runStatus: "running", runId: "run-1" });
    renderDetailPage("pipe-1", store);
    expect(await screen.findByRole("button", { name: "Dry run" })).toBeDisabled();
  });

  it("Dry run button is enabled when runStatus is null", async () => {
    renderDetailPage("pipe-1");
    expect(await screen.findByRole("button", { name: "Dry run" })).toBeEnabled();
  });

  it("run history shows 'Dry run' badge for status=dry_run", async () => {
    const dryRun: PipelineRunRecord = {
      id: "run-dry-1",
      pipelineId: "pipe-1",
      status: "dry_run",
      startedAt: "2026-05-01T12:00:00Z",
      completedAt: "2026-05-01T12:00:01Z",
      rowCount: 5,
      errorLog: null,
      triggerSource: "manual",
      assertions: { passed: 0, warnFailed: 0, errorFailed: 0, failures: [] },
    };
    // HEL-1354: run history is fetched when the Runs tab is opened (not seeded into the store).
    fetchRunHistoryMock.mockResolvedValue([dryRun]);
    renderDetailPage("pipe-1");
    openRunHistory();
    await waitFor(() => expect(screen.queryByText("Loading run history…")).not.toBeInTheDocument());
    // HEL sweep F-137: the run-history status badge is now the shared
    // `StatusChip` primitive (`.ui-status-chip--neutral.ui-status-chip--
    // dashed`), not the bespoke `.run-history-modal__status--dry_run` class.
    // Scoped to that element specifically — the page's own "Dry run" action
    // button (same visible text) is also on screen underneath the modal.
    const badge = screen.getByText("Dry run", { selector: ".ui-status-chip" });
    expect(badge).toHaveClass(
      "ui-status-chip",
      "ui-status-chip--neutral",
      "ui-status-chip--dashed",
    );
  });
});

// ── HEL-198: Success toast wording ───────────────────────────────────────────

describe("PipelineDetailPage run success message (HEL-198)", () => {
  beforeEach(() => {
    runPipelineMock.mockResolvedValue({
      rowCount: 3,
      rows: [{}, {}, {}],
      stepRowCounts: {},
      sourceRowCount: 0,
    });
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    getPipelineStepsMock.mockResolvedValue([]);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
    updatePipelineMock.mockResolvedValue(defaultPipeline);
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("shows 'Snapshot replaced: N rows' for a successful non-dry run", () => {
    const store = makeStore([], {
      runStatus: "succeeded",
      runIsDry: false,
      runRowCount: 3,
    });
    renderDetailPage("pipe-1", store);
    expect(screen.getByLabelText("Run status: succeeded")).toHaveTextContent(
      "Snapshot replaced: 3 rows",
    );
  });

  it("shows 'Preview: N rows' for a successful dry run", () => {
    const store = makeStore([], {
      runStatus: "succeeded",
      runIsDry: true,
      runRowCount: 2,
    });
    renderDetailPage("pipe-1", store);
    expect(screen.getByLabelText("Run status: succeeded")).toHaveTextContent("Preview: 2 rows");
  });

  it("shows 'Snapshot replaced: 0 rows' when non-dry run produces no rows", () => {
    const store = makeStore([], {
      runStatus: "succeeded",
      runIsDry: false,
      runRowCount: 0,
    });
    renderDetailPage("pipe-1", store);
    expect(screen.getByLabelText("Run status: succeeded")).toHaveTextContent(
      "Snapshot replaced: 0 rows",
    );
  });

  it("clicking Run dispatches submitPipelineRun without dryRun flag", async () => {
    renderDetailPage("pipe-1");
    fireEvent.click(await screen.findByRole("button", { name: "Run pipeline" }));
    await waitFor(() => {
      expect(runPipelineMock).toHaveBeenCalledWith("pipe-1", undefined);
    });
  });

  it("clicking Dry run dispatches submitPipelineRun with dryRun=true", async () => {
    renderDetailPage("pipe-1");
    fireEvent.click(await screen.findByRole("button", { name: "Dry run" }));
    await waitFor(() => {
      expect(runPipelineMock).toHaveBeenCalledWith("pipe-1", true);
    });
  });
});

// ---- HEL-199: StatusBadge running/queued visual states (task 3.8) ----------

describe("PipelineDetailPage StatusBadge running and queued states (HEL-199)", () => {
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
    updatePipelineMock.mockResolvedValue(defaultPipeline);
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  // 3.8a — spinner class applied for running status
  it("header status badge has --running class when runStatus is running", () => {
    const store = makeStore([], { runStatus: "running", runId: "run-spin" });
    renderDetailPage("pipe-1", store);
    const badge = screen.getByLabelText("Run status: running");
    expect(badge).toHaveClass("spine-header__run-status--running");
  });

  // 3.8b — pulse class applied for queued status
  it("header status badge has --queued class when runStatus is queued", () => {
    const store = makeStore([], { runStatus: "queued", runId: "run-pulse" });
    renderDetailPage("pipe-1", store);
    const badge = screen.getByLabelText("Run status: queued");
    expect(badge).toHaveClass("spine-header__run-status--queued");
  });

  // 3.8c — history modal status badge uses --running class
  it("history modal status badge renders with --running class for running status", async () => {
    const run = {
      id: "run-hist-1",
      pipelineId: "pipe-1",
      status: "running" as const,
      startedAt: "2026-05-01T10:00:00Z",
      completedAt: null,
      rowCount: null,
      errorLog: null,
      triggerSource: "manual" as const,
      assertions: { passed: 0, warnFailed: 0, errorFailed: 0, failures: [] },
    };
    // HEL-1354: run history is fetched when the Runs tab is opened (not seeded into the store).
    fetchRunHistoryMock.mockResolvedValue([run]);
    renderDetailPage("pipe-1");
    openRunHistory();
    await waitFor(() => expect(screen.queryByText("Loading run history…")).not.toBeInTheDocument());
    // HEL sweep F-137: shared `StatusChip` primitive, accent intent.
    const badge = screen.getByText("Running…");
    expect(badge).toHaveClass("ui-status-chip", "ui-status-chip--accent");
  });

  // 3.8d — history modal status badge uses --queued class
  it("history modal status badge renders with --queued class for queued status", async () => {
    const run = {
      id: "run-hist-2",
      pipelineId: "pipe-1",
      status: "queued" as const,
      startedAt: "2026-05-01T10:00:00Z",
      completedAt: null,
      rowCount: null,
      errorLog: null,
      triggerSource: "manual" as const,
      assertions: { passed: 0, warnFailed: 0, errorFailed: 0, failures: [] },
    };
    // HEL-1354: run history is fetched when the Runs tab is opened (not seeded into the store).
    fetchRunHistoryMock.mockResolvedValue([run]);
    renderDetailPage("pipe-1");
    openRunHistory();
    await waitFor(() => expect(screen.queryByText("Loading run history…")).not.toBeInTheDocument());
    // HEL sweep F-137: shared `StatusChip` primitive, accent intent.
    const badge = screen.getByText("Queued…");
    expect(badge).toHaveClass("ui-status-chip", "ui-status-chip--accent");
  });
});
