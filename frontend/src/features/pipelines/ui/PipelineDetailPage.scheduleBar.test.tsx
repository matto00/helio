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
  putPipelineSchedule,
  getPipelineStepCatalog,
} from "../services/pipelineService";
import type { PipelineSummary } from "../types/pipelineStep";
import type { PipelineSchedule } from "../types/pipelineSchedule";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
  makeStore,
  renderDetailPage,
  renderDetailPageSettled,
  openPipelineActionsMenu,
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
const putPipelineScheduleMock = jest.mocked(putPipelineSchedule);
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

  it("status indicator shows 'Failed' when runStatus is failed", () => {
    const store = makeStore([], { runStatus: "failed", runId: "run-4", runError: "out of memory" });
    renderDetailPage("pipe-1", store);
    expect(screen.getByText(/Failed.*out of memory/)).toBeInTheDocument();
  });
});

// ── Task 4.4 — schedule bar (HEL-416) ────────────────────────────────────────

describe("PipelineDetailPage schedule bar (HEL-416)", () => {
  const sampleSchedule: PipelineSchedule = {
    id: "sched-1",
    pipelineId: "pipe-1",
    kind: "interval",
    expression: "15m",
    enabled: true,
    timezone: "UTC",
    nextRunAt: "2026-05-01T11:00:00Z",
    lastRunAt: null,
    createdAt: "2026-05-01T10:00:00Z",
    updatedAt: "2026-05-01T10:00:00Z",
  };

  // HEL-1837: schedule writes are the pipeline owner's alone, so these exercise the owner.
  const owned: PipelineSummary = { ...defaultPipeline, ownerId: "user-1" };
  const ownerStore = () => makeStore([], { currentPipeline: owned }, "user-1");

  beforeAll(() => {
    // jsdom doesn't implement HTMLDialogElement.showModal — stub it for the run-history modal and the step sheet.
    stubDialogMethods();
  });

  beforeEach(() => {
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(owned);
    getPipelineStepsMock.mockResolvedValue([]);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
  });

  afterEach(() => {
    jest.clearAllMocks();
    getPipelineScheduleMock.mockRejectedValue(axiosError(404));
  });

  it("shows 'Add schedule' for a pipeline with no schedule — existing layout unaffected", async () => {
    getPipelineScheduleMock.mockRejectedValueOnce(axiosError(404));
    await renderDetailPageSettled("pipe-1", ownerStore());

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Add schedule" })).toBeInTheDocument();
    });
    // The rest of the editor still renders exactly as before.
    expect(screen.getByText("Test Source")).toBeInTheDocument();
    expect(screen.getByText("Run pipeline")).toBeInTheDocument();
  });

  it("shows the schedule's expression and next-run time for a pipeline with a schedule", async () => {
    getPipelineScheduleMock.mockResolvedValueOnce(sampleSchedule);
    renderDetailPage("pipe-1", ownerStore());

    await waitFor(() => {
      expect(screen.getByText("Every 15m")).toBeInTheDocument();
    });
    await openPipelineActionsMenu();
    expect(screen.getByRole("menuitem", { name: "Edit schedule" })).toBeInTheDocument();
  });

  it("dispatches fetchPipelineSchedule on mount", async () => {
    renderDetailPage("pipe-1", ownerStore());
    await waitFor(() => {
      expect(getPipelineScheduleMock).toHaveBeenCalledWith("pipe-1");
    });
  });

  it("pausing from the actions menu calls PUT with the unchanged kind/expression/timezone", async () => {
    getPipelineScheduleMock.mockResolvedValueOnce(sampleSchedule);
    putPipelineScheduleMock.mockResolvedValueOnce({ ...sampleSchedule, enabled: false });
    renderDetailPage("pipe-1", ownerStore());

    // The schedule chip shows the loaded schedule; enable/disable lives in the actions menu.
    await screen.findByText("Every 15m");
    await openPipelineActionsMenu();
    fireEvent.click(screen.getByRole("menuitem", { name: "Pause schedule" }));

    await waitFor(() => {
      expect(putPipelineScheduleMock).toHaveBeenCalledWith("pipe-1", {
        kind: "interval",
        expression: "15m",
        enabled: false,
        timezone: "UTC",
      });
    });
  });

  it("activating 'Set schedule' opens the schedule dialog", async () => {
    renderDetailPage("pipe-1", ownerStore());

    await openPipelineActionsMenu();
    const setScheduleItem = await screen.findByRole("menuitem", { name: "Set schedule" });
    fireEvent.click(setScheduleItem);

    expect(screen.getByRole("dialog", { name: "Pipeline schedule" })).toBeInTheDocument();
  });
});
