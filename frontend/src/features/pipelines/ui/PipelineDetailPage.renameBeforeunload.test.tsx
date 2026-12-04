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
import type { PipelineAnalyzeResponse, PipelineStep } from "../types/pipelineStep";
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

  it("status indicator shows 'Running' when runStatus is running", () => {
    const store = makeStore([], { runStatus: "running", runId: "run-2" });
    renderDetailPage("pipe-1", store);
    expect(screen.getByText("Running…")).toBeInTheDocument();
  });
});

// ── Rename step config round-trip ─────────────────────────────────────────────

describe("PipelineDetailPage rename step config", () => {
  const persistedRenameStep: PipelineStep = {
    id: "step-rename-1",
    pipelineId: "pipe-1",
    position: 0,
    type: "rename",
    config: { renames: { name: "full_name" } },
    createdAt: "",
    updatedAt: "",
  };

  const analyzeResponseWithRename: PipelineAnalyzeResponse = {
    id: "pipe-1",
    name: "Test Pipeline",
    sourceSchemas: [
      {
        rootId: "root-1",
        sourceSchema: [
          { name: "id", type: "string" },
          { name: "name", type: "string" },
          { name: "dept", type: "string" },
        ],
      },
    ],
    steps: [
      {
        id: "step-rename-1",
        position: 0,
        type: "rename",
        config: { renames: { name: "full_name" } },
        inputSchema: [
          { name: "id", type: "string" },
          { name: "name", type: "string" },
          { name: "dept", type: "string" },
        ],
        outputSchema: [
          { name: "id", type: "string" },
          { name: "full_name", type: "string" },
          { name: "dept", type: "string" },
        ],
        validationError: undefined,
      },
    ],
    costVerdict: { autoRunnable: true, stepCount: 1, reasons: [], canRun: true },
    callerRole: "owner",
    warnings: [],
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
      type: "rename",
      config: { renames: {} },
      createdAt: "",
      updatedAt: "",
    });
    analyzePipelineMock.mockResolvedValue(analyzeResponseWithRename);
    updatePipelineStepMock.mockResolvedValue({
      id: "step-rename-1",
      pipelineId: "pipe-1",
      position: 0,
      type: "rename",
      config: { renames: { name: "full_name" } },
      createdAt: "",
      updatedAt: "",
    });
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("rename step card shows field rows from the analyze inputSchema", async () => {
    getPipelineStepsMock.mockResolvedValue([persistedRenameStep]);
    renderDetailPage("pipe-1");

    await waitFor(() => {
      expect(screen.getByRole("button", { name: /Rename column/i })).toBeInTheDocument();
    });

    openStepSheet(/Rename column/i);

    // Each field from the analyze inputSchema gets a text input
    await waitFor(() => {
      expect(screen.getByRole("textbox", { name: "New name for id" })).toBeInTheDocument();
      expect(screen.getByRole("textbox", { name: "New name for name" })).toBeInTheDocument();
      expect(screen.getByRole("textbox", { name: "New name for dept" })).toBeInTheDocument();
    });
  });

  it("hydrates text inputs from the persisted step config on reload", async () => {
    getPipelineStepsMock.mockResolvedValue([persistedRenameStep]);
    renderDetailPage("pipe-1");

    await waitFor(() => {
      expect(screen.getByRole("button", { name: /Rename column/i })).toBeInTheDocument();
    });

    openStepSheet(/Rename column/i);

    // "name" → "full_name" should be pre-filled; others empty
    await waitFor(() => {
      expect(screen.getByRole("textbox", { name: "New name for name" })).toHaveValue("full_name");
      expect(screen.getByRole("textbox", { name: "New name for id" })).toHaveValue("");
      expect(screen.getByRole("textbox", { name: "New name for dept" })).toHaveValue("");
    });
  });

  it("text input change goes into the draft and is not PATCHed", async () => {
    getPipelineStepsMock.mockResolvedValue([persistedRenameStep]);
    renderDetailPage("pipe-1");

    await waitFor(() => {
      expect(screen.getByRole("button", { name: /Rename column/i })).toBeInTheDocument();
    });

    openStepSheet(/Rename column/i);

    await waitFor(() => {
      expect(screen.getByRole("textbox", { name: "New name for dept" })).toBeInTheDocument();
    });

    fireEvent.change(screen.getByRole("textbox", { name: "New name for dept" }), {
      target: { value: "department" },
    });

    await waitFor(() => {
      expect(document.querySelector('[data-slot="draft-status"]')).toHaveTextContent(
        "Draft · unsaved changes",
      );
    });
    expect(screen.getByRole("textbox", { name: "New name for dept" })).toHaveValue("department");
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 700));
    });
    expect(updatePipelineStepMock).not.toHaveBeenCalled();
  });

  it("clearing a rename input removes the field key from the draft config", async () => {
    getPipelineStepsMock.mockResolvedValue([persistedRenameStep]);
    renderDetailPage("pipe-1");

    await waitFor(() => {
      expect(screen.getByRole("button", { name: /Rename column/i })).toBeInTheDocument();
    });

    openStepSheet(/Rename column/i);

    // Confirm the "name" input is pre-filled with "full_name"
    await waitFor(() => {
      expect(screen.getByRole("textbox", { name: "New name for name" })).toHaveValue("full_name");
    });

    fireEvent.change(screen.getByRole("textbox", { name: "New name for name" }), {
      target: { value: "" },
    });

    // The summary the spine row shows for the DRAFT config no longer lists the cleared rename, and nothing is sent.
    await waitFor(() => {
      expect(document.querySelector('[data-slot="draft-status"]')).toHaveTextContent(
        "Draft · unsaved changes",
      );
    });
    expect(screen.getByRole("textbox", { name: "New name for name" })).toHaveValue("");
    expect(updatePipelineStepMock).not.toHaveBeenCalled();
  });
});

// ── Task 4.8 — beforeunload registration and cleanup ─────────────────────────

describe("PipelineDetailPage beforeunload", () => {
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
  });

  it("sets returnValue on beforeunload event when form is dirty", async () => {
    renderDetailPage("pipe-1");
    await act(async () => {});

    await screen.findByRole("button", { name: "Pipeline actions" });
    chooseHeaderAction("Rename");
    const input = screen.getByRole("textbox", { name: "Pipeline name" });
    fireEvent.change(input, { target: { value: "Dirty Value" } });
    fireEvent.blur(input);

    await waitFor(() => expect(screen.getByLabelText("Save pipeline")).toBeInTheDocument());

    const event = new Event("beforeunload") as BeforeUnloadEvent;
    Object.defineProperty(event, "returnValue", { writable: true, value: "" });
    act(() => {
      window.dispatchEvent(event);
    });

    expect(event.returnValue).toBe("");
  });

  it("does not set returnValue on beforeunload when form is clean", async () => {
    renderDetailPage("pipe-1");
    await act(async () => {});

    const event = new Event("beforeunload") as BeforeUnloadEvent;
    Object.defineProperty(event, "returnValue", { writable: true, value: "original" });
    act(() => {
      window.dispatchEvent(event);
    });

    // returnValue should not be changed since the form is clean
    expect(event.returnValue).toBe("original");
  });
});
