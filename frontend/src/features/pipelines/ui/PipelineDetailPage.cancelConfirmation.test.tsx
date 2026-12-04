import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import { chooseHeaderAction, openStepSheet, stubDialogMethods } from "./pipelineMobileTestKit";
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
import type { PipelineStep } from "../types/pipelineStep";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
  makeStore,
  renderDetailPage,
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

  it("status indicator shows 'Queued' when runStatus is queued", () => {
    const store = makeStore([], { runStatus: "queued", runId: "run-1" });
    renderDetailPage("pipe-1", store);
    expect(screen.getByLabelText("Run status: queued")).toBeInTheDocument();
    expect(screen.getByText("Queued…")).toBeInTheDocument();
  });
});

// ── Task 4.7 — Cancel confirmation flow ─────────────────────────────────────

describe("PipelineDetailPage Cancel confirmation", () => {
  beforeAll(() => {
    // jsdom doesn't implement HTMLDialogElement.showModal — stub it for the run-history modal and the step sheet.
    stubDialogMethods();
  });

  beforeEach(() => {
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
  });

  beforeEach(() => {
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    getPipelineStepsMock.mockResolvedValue([]);
    updatePipelineMock.mockResolvedValue(defaultPipeline);
  });

  afterEach(() => {
    jest.clearAllMocks();
    jest.restoreAllMocks();
  });

  async function makeDirty() {
    await act(async () => {});
    await screen.findByRole("button", { name: "Pipeline actions" });
    chooseHeaderAction("Rename");
    const input = screen.getByRole("textbox", { name: "Pipeline name" });
    fireEvent.change(input, { target: { value: "Dirty Name" } });
    fireEvent.blur(input);
    await waitFor(() => expect(screen.getByLabelText("Cancel changes")).toBeInTheDocument());
  }

  it("navigates to /pipelines when user confirms inline discard prompt", async () => {
    renderDetailPage("pipe-1");
    await makeDirty();

    fireEvent.click(screen.getByLabelText("Cancel changes"));
    fireEvent.click(screen.getByLabelText("Discard changes"));

    await waitFor(() => {
      expect(screen.getByText("Pipelines List")).toBeInTheDocument();
    });
  });

  it("stays on page when user dismisses inline discard prompt", async () => {
    renderDetailPage("pipe-1");
    await makeDirty();

    fireEvent.click(screen.getByLabelText("Cancel changes"));
    expect(
      screen.getByRole("alertdialog", { name: "Discard unsaved changes" }),
    ).toBeInTheDocument();
    fireEvent.click(screen.getByLabelText("Keep editing"));

    expect(screen.queryByText("Pipelines List")).not.toBeInTheDocument();
    // Cancel button restored after dismissing the confirm.
    expect(screen.getByLabelText("Cancel changes")).toBeInTheDocument();
  });
});

// ── Select step config round-trip ─────────────────────────────────────────────

describe("PipelineDetailPage select step config round-trip", () => {
  const persistedSelectStep: PipelineStep = {
    id: "step-uuid-1",
    pipelineId: "pipe-1",
    position: 0,
    type: "select",
    config: { fields: ["id", "name"] },
    createdAt: "",
    updatedAt: "",
  };

  beforeAll(() => {
    // jsdom doesn't implement HTMLDialogElement.showModal — stub it for the run-history modal and the step sheet.
    stubDialogMethods();
  });

  beforeEach(() => {
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    updatePipelineMock.mockResolvedValue(defaultPipeline);
    createPipelineStepMock.mockResolvedValue({
      id: "step-uuid-new",
      pipelineId: "pipe-1",
      position: 0,
      type: "select",
      config: { fields: [] },
      createdAt: "",
      updatedAt: "",
    });
    // Analyze response provides inputSchema for the step so SelectFieldsConfig
    // renders the correct checklist without needing a run-result.
    analyzePipelineMock.mockResolvedValue({
      id: "pipe-1",
      name: "Test Pipeline",
      sourceSchemas: [
        {
          rootId: "root-1",
          sourceSchema: [
            { name: "id", type: "string" },
            { name: "name", type: "string" },
            { name: "value", type: "string" },
          ],
        },
      ],
      steps: [
        {
          id: "step-uuid-1",
          position: 0,
          type: "select",
          config: { fields: ["id", "name"] },
          inputSchema: [
            { name: "id", type: "string" },
            { name: "name", type: "string" },
            { name: "value", type: "string" },
          ],
          outputSchema: [
            { name: "id", type: "string" },
            { name: "name", type: "string" },
          ],
          validationError: undefined,
        },
      ],
      costVerdict: { autoRunnable: true, stepCount: 1, reasons: [], canRun: true },
      callerRole: "owner",
      warnings: [],
    });
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("restores previously selected fields when a persisted select step is expanded", async () => {
    getPipelineStepsMock.mockResolvedValue([persistedSelectStep]);
    const store = makeStore([], {});
    renderDetailPage("pipe-1", store);

    // Wait for the persisted step to be loaded and rendered
    await waitFor(() => {
      expect(screen.getByRole("button", { name: /Select fields/i })).toBeInTheDocument();
    });

    openStepSheet(/Select fields/i);

    // Previously saved fields should be checked; unsaved field should not be
    await waitFor(() => {
      expect(screen.getByLabelText("id")).toBeChecked();
      expect(screen.getByLabelText("name")).toBeChecked();
      expect(screen.getByLabelText("value")).not.toBeChecked();
    });
  });
});
