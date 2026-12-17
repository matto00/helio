// HEL-1321 — an AI draft step is created when its config first becomes complete. The create
// resolving swaps the temp id for the server id in place; the card must NOT remount collapsed
// (its React key is stable across the swap), and an edit made while the POST was in flight must
// reach the server. The create POST is held on a deferred promise so the window is deterministic
// (the draft path issues no post-create steps GET, unlike HEL-1294's create-immediately paths).
import { act, fireEvent, render, waitFor, within } from "@testing-library/react";
import { AxiosError } from "axios";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { Provider } from "react-redux";
import { configureStore } from "@reduxjs/toolkit";
import { ThemeProvider } from "../../../theme/ThemeProvider";
import { sourcesReducer } from "../../sources/state/sourcesSlice";
import { sourceSamplesReducer } from "../../sources/state/sourceSamplesSlice";
import { authReducer } from "../../auth/state/authSlice";
import { dashboardsReducer } from "../../dashboards/state/dashboardsSlice";
import { layoutHistoryReducer } from "../../layout/state/layoutHistorySlice";
import { panelsReducer } from "../../panels/state/panelsSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import { pipelinesReducer } from "../state/pipelinesSlice";
import { outputsReducer } from "../state/outputsSlice";
import { OverlayProvider } from "../../../shared/chrome/OverlayProvider";
import { PipelineDetailPage } from "./PipelineDetailPage";
import { installPhoneShell, settled } from "./pipelineDetailPageTestUtils";
import { stepRows, stepSheet, stubDialogMethods } from "./pipelineMobileTestKit";
import {
  analyzePipeline,
  createPipelineStep,
  duplicatePipelineStep,
  fetchRunHistory,
  getPipelineById,
  getPipelineSchedule,
  getPipelineStepCatalog,
  getPipelineSteps,
  updatePipelineStep,
  updatePipelineStepEnabled,
} from "../services/pipelineService";
import type { PipelineStepCatalog } from "../types/pipelineStepCatalog";
import type { PipelineAnalyzeResponse, PipelineStep, PipelineSummary } from "../types/pipelineStep";
import {
  chooseSelectOption,
  instructionBox,
  draftMarkerInSheet,
  addTrunkDraft,
} from "../test/PipelineDetailPageDraftCreateHelpers";

jest.mock("../services/pipelineService", () => ({
  runPipeline: jest.fn(),
  fetchRunHistory: jest.fn(),
  getPipelineById: jest.fn(),
  getPipelineSteps: jest.fn(),
  reorderPipelineSteps: jest.fn(),
  updatePipeline: jest.fn(),
  updatePipelineStep: jest.fn(),
  updatePipelineStepEnabled: jest.fn(),
  createPipelineStep: jest.fn(),
  duplicatePipelineStep: jest.fn(),
  deletePipelineStep: jest.fn(),
  analyzePipeline: jest.fn(),
  fetchStepPreview: jest.fn(),
  getPipelineSchedule: jest.fn(),
  getPipelineStepCatalog: jest.fn(),
  getPipelineShapeCatalog: jest.fn(),
  listPipelinePermissions: jest.fn(),
}));

const createPipelineStepMock = jest.mocked(createPipelineStep);
const getPipelineStepsMock = jest.mocked(getPipelineSteps);
const updatePipelineStepMock = jest.mocked(updatePipelineStep);
const analyzePipelineMock = jest.mocked(analyzePipeline);

const catalog: PipelineStepCatalog = {
  groups: [
    { id: "filter-shape", label: "Filter & shape" },
    { id: "ai", label: "AI" },
  ],
  steps: [
    {
      kind: "rename",
      label: "Rename column",
      description: "Rename one or more columns.",
      group: "filter-shape",
      authorable: true,
    },
    {
      kind: "filter",
      label: "Filter rows",
      description: "Keep only matching rows.",
      group: "filter-shape",
      authorable: true,
    },
    {
      kind: "generatetext",
      label: "Generate text",
      description: "Generate text with AI.",
      group: "ai",
      authorable: true,
    },
  ],
};

const pipeline: PipelineSummary = {
  id: "pipe-1",
  name: "Test Pipeline",
  roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Test Source" }],
  lastRunStatus: null,
  lastRunAt: null,
  lastRunRowCount: null,
};

const schema = [
  { name: "id", type: "string" },
  { name: "dept", type: "string" },
];

const analyzeResponse: PipelineAnalyzeResponse = {
  id: "pipe-1",
  name: "Test Pipeline",
  sourceSchemas: [{ rootId: "root-1", sourceSchema: schema }],
  steps: ["anchor-1", "real-1"].map((id, position) => ({
    id,
    position,
    type: "rename" as const,
    config: { renames: {} },
    inputSchema: schema,
    outputSchema: schema,
  })),
  costVerdict: { autoRunnable: true, stepCount: 1, reasons: [], canRun: true },
  callerRole: "owner",
  warnings: [],
};

function makeStore() {
  return configureStore({
    reducer: {
      auth: authReducer,
      dashboards: dashboardsReducer,
      layoutHistory: layoutHistoryReducer,
      panels: panelsReducer,
      sources: sourcesReducer,
      sourceSamples: sourceSamplesReducer,
      pipelines: pipelinesReducer,
      outputs: outputsReducer,
      toasts: toastsReducer,
    } as never,
    preloadedState: {
      sources: { items: [], status: "succeeded" as const, error: null },
      pipelines: {
        items: [],
        status: "idle" as const,
        error: null,
        createStatus: "idle" as const,
        createError: null,
        runId: null,
        runStatus: null,
        runError: null,
        runIsDry: null,
        runHistory: {},
        currentPipeline: pipeline,
        currentPipelineStatus: "succeeded" as const,
        currentPipelineError: null,
        steps: {},
        stepsStatus: {},
        stepsError: {},
        updateStatus: "idle" as const,
        updateError: null,
        runResult: null,
        runSourceTruncated: false,
        runSourceAvailableRowCount: null,
        runTruncationNotice: null,
        analyzeResult: {},
        analyzeStatus: {},
        analyzeError: {},
        schedule: {},
        scheduleStatus: {},
        scheduleError: {},
        scheduleSaveStatus: "idle" as const,
        scheduleSaveError: null,
        definitionChangedOutside: { pipelineId: null, seq: 0 },
      },
    } as never,
  });
}

function renderPage(store = makeStore()) {
  return render(
    <MemoryRouter initialEntries={["/pipelines/pipe-1"]}>
      <ThemeProvider>
        <Provider store={store}>
          <OverlayProvider>
            <Routes>
              <Route path="/pipelines/:id" element={<PipelineDetailPage />} />
            </Routes>
          </OverlayProvider>
        </Provider>
      </ThemeProvider>
    </MemoryRouter>,
  );
}

/** `renderPage`, then lets the mount's own steps fetch settle. */
const renderPageSettled = (store = makeStore()) => settled(renderPage(store));

function aiPersisted(
  id: string,
  position: number,
  parentStepId: string | null = null,
): PipelineStep {
  return {
    id,
    pipelineId: "pipe-1",
    position,
    type: "generatetext",
    parentStepId,
    config: { inputField: "notes", instruction: "Summarize", outputField: "summary" },
    createdAt: "",
    updatedAt: "",
  } as PipelineStep;
}

const notesSchema = [{ name: "notes", type: "string" }];

function deferredCreate() {
  let resolve: (s: PipelineStep) => void = () => {};
  let reject: (e: Error) => void = () => {};
  createPipelineStepMock.mockReturnValueOnce(
    new Promise<PipelineStep>((res, rej) => {
      resolve = res;
      reject = rej;
    }),
  );
  return {
    resolve: (s: PipelineStep) => act(async () => resolve(s)),
    reject: (e: Error) => act(async () => reject(e)),
  };
}

/** Completes the open Generate-text draft's config (create fires). */
async function completeDraft(field = "notes") {
  chooseSelectOption(/input field to generate from/i, field);
  fireEvent.change(instructionBox(), { target: { value: "Summarize" } });
  fireEvent.change(within(stepSheet()).getByRole("textbox", { name: /destination field/i }), {
    target: { value: "summary" },
  });
  await waitFor(() => expect(createPipelineStepMock).toHaveBeenCalledTimes(1));
}

// The page logic under test is layout-independent; this file runs it through the phone layout (HEL-1582). jsdom has
// no `matchMedia`, so stub the phone shell.
let restorePhoneShell: () => void = () => {};
beforeEach(() => {
  restorePhoneShell = installPhoneShell();
});
afterEach(() => {
  restorePhoneShell();
});

describe("PipelineDetailPage — an AI draft's card survives its own create (HEL-1321)", () => {
  beforeAll(() => {
    stubDialogMethods();
  });

  beforeEach(() => {
    jest.mocked(fetchRunHistory).mockResolvedValue([]);
    jest.mocked(getPipelineById).mockResolvedValue(pipeline);
    jest.mocked(getPipelineSchedule).mockRejectedValue({
      isAxiosError: true,
      response: { status: 404, data: undefined },
    });
    jest.mocked(getPipelineStepCatalog).mockResolvedValue(catalog);
    analyzePipelineMock.mockResolvedValue({
      ...analyzeResponse,
      sourceSchemas: [{ rootId: "root-1", sourceSchema: notesSchema }],
      steps: [
        {
          id: "anchor-1",
          position: 0,
          type: "rename" as const,
          config: { renames: {} },
          inputSchema: notesSchema,
          outputSchema: notesSchema,
        },
      ],
    });
    getPipelineStepsMock.mockResolvedValue([]);
    updatePipelineStepMock.mockResolvedValue(aiPersisted("ai-1", 0));
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("an edit after the swap goes into the draft for the persisted id, with the card still open", async () => {
    const create = deferredCreate();
    await renderPageSettled();
    await addTrunkDraft();
    await completeDraft();
    await create.resolve(aiPersisted("ai-1", 0));
    await waitFor(() => expect(draftMarkerInSheet()).not.toBeInTheDocument());

    fireEvent.change(instructionBox(), { target: { value: "Summarize later" } });
    await waitFor(() =>
      expect(document.querySelector('[data-slot="draft-status"]')).toHaveTextContent(
        "Draft · unsaved changes",
      ),
    );
    expect(instructionBox()).toHaveValue("Summarize later");
    expect(updatePipelineStepMock).not.toHaveBeenCalled();
    expect(createPipelineStepMock).toHaveBeenCalledTimes(1);
  });

  it("shows an inline error when saving the in-flight edit is rejected", async () => {
    updatePipelineStepMock.mockRejectedValue(
      new AxiosError("Request failed", "ERR_BAD_REQUEST", undefined, undefined, {
        status: 422,
        data: { message: "instruction is too long" },
      } as never),
    );
    const create = deferredCreate();
    await renderPageSettled();
    await addTrunkDraft();
    await completeDraft();

    fireEvent.change(instructionBox(), { target: { value: "Summarize briefly" } });
    await create.resolve(aiPersisted("ai-1", 0));

    expect(await within(stepSheet()).findByText(/instruction is too long/)).toBeInTheDocument();
    expect(stepSheet()).toHaveAttribute("open");
  });

  it("a later full resync keeps the created draft, and the sheet follows the step it added", async () => {
    const create = deferredCreate();
    await renderPageSettled();
    await addTrunkDraft();
    await completeDraft();
    await create.resolve(aiPersisted("ai-1", 0));
    await waitFor(() => expect(draftMarkerInSheet()).not.toBeInTheDocument());

    // HEL-1345 D5 — a create-immediately add no longer resyncs (it applies the response delta), so
    // the full-list replace is triggered by a caller that still uses `syncStepsFromServer`:
    // duplicating the created draft's step. The `renderKey`-across-full-replace path stays
    // exercised.
    jest.mocked(duplicatePipelineStep).mockResolvedValue(aiPersisted("ai-2", 1));
    getPipelineStepsMock.mockResolvedValue([aiPersisted("ai-1", 0), aiPersisted("ai-2", 1)]);
    fireEvent.click(within(stepSheet()).getByRole("button", { name: "Duplicate step" }));
    await waitFor(() => expect(stepRows()).toHaveLength(2));
    await act(async () => {});

    // WHICH step: the created draft (ai-1) stays first and keeps its place; the step the duplicate added
    // (ai-2, second) opens in the one sheet, as a step added on the desktop is selected.
    expect(stepRows()[0]).toHaveAccessibleName(/^Step 1: Generate text/);
    expect(stepRows()[1]).toHaveAccessibleName(/^Step 2: Generate text/);
    expect(stepSheet()).toHaveAttribute("open");
    expect(within(stepSheet()).getByLabelText("Step 2 Generate text")).toBeInTheDocument();
    // Reopening the created draft shows its own, persisted editor (not lost by the full replace).
    fireEvent.click(stepRows()[0]);
    expect(within(stepSheet()).getByLabelText("Step 1 Generate text")).toBeInTheDocument();
    expect(instructionBox()).toHaveValue("Summarize");
  });

  it("an enable toggle on a created draft keeps its sheet open", async () => {
    jest.mocked(updatePipelineStepEnabled).mockResolvedValue({
      ...aiPersisted("ai-1", 0),
      enabled: false,
    });
    const create = deferredCreate();
    await renderPageSettled();
    await addTrunkDraft();
    await completeDraft();
    await create.resolve(aiPersisted("ai-1", 0));
    await waitFor(() => expect(draftMarkerInSheet()).not.toBeInTheDocument());

    const sheet = stepSheet();
    fireEvent.click(within(sheet).getByRole("button", { name: "Disable step" }));
    await within(sheet).findByRole("button", { name: "Enable step" });
    expect(updatePipelineStepEnabled).not.toHaveBeenCalled();

    expect(stepSheet()).toBe(sheet);
    expect(sheet).toHaveAttribute("open");
  });
});
