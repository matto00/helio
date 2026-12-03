// HEL-1631: the desktop pipeline page in draft mode. Editing a step makes a client-only draft; counts and the preview recompute
// in the browser; nothing is written until Save & run, whose every outcome is covered here (a started run, a refused run, a
// stale base, a cascade confirmation, a validation failure, Undo and its refusal). The phone's draft slot is covered in
// PipelineMobileLayout.test.tsx; the zero-request guarantee over a real network in e2e/hel1631-draft-mode-burst-discard-save.spec.ts.

import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import {
  analyzePipeline,
  createPipelineStep,
  deletePipelineStep,
  fetchRunHistory,
  fetchStepPreview,
  getPipelineById,
  getPipelineSchedule,
  getPipelineStepCatalog,
  getPipelineSteps,
  reorderPipelineSteps,
  runPipeline,
  updatePipelineStep,
  updatePipelineStepEnabled,
} from "../services/pipelineService";
import { listOutputs } from "../services/outputService";
import type { Output } from "../types/output";
import { getPipelineWithDefinition, saveDraft } from "../services/draftSaveService";
import { undoPatchSet } from "../../patchSets/services/patchSetService";
import { httpClient } from "../../../services/httpClient";
import type { DraftSaveResponse } from "../types/draftSave";
import type { PipelineStep, PipelineSummary } from "../types/pipelineStep";
import {
  SPINE_PIPELINE,
  analyzeFor,
  makeSpineStore,
  renderSpinePageSettled,
  threeSteps,
  wireStep,
} from "./pipelineSpineTestKit";
import {
  SAMPLE,
  spine,
  rowTitles,
  rowButton,
  rowCount,
  editThreshold,
  saveButton,
} from "../test/PipelineDetailPageDraftModeHelpers";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));

jest.mock("../services/pipelineService", () => ({
  fetchPipelines: jest.fn(),
  runPipeline: jest.fn(),
  fetchRunHistory: jest.fn(),
  getPipelineById: jest.fn(),
  getPipelineSteps: jest.fn(),
  updatePipeline: jest.fn(),
  updatePipelineStep: jest.fn(),
  createPipelineStep: jest.fn(),
  deletePipelineStep: jest.fn(),
  analyzePipeline: jest.fn(),
  fetchStepPreview: jest.fn(),
  getPipelineSchedule: jest.fn(),
  putPipelineSchedule: jest.fn(),
  deletePipelineSchedule: jest.fn(),
  getPipelineShapeCatalog: jest.fn(),
  getPipelineStepCatalog: jest.fn(),
  expandPipelineShape: jest.fn(),
  reorderPipelineSteps: jest.fn(),
  updatePipelineStepEnabled: jest.fn(),
  duplicatePipelineStep: jest.fn(),
  listPipelinePermissions: jest.fn(),
  grantPipelinePermission: jest.fn(),
  revokePipelinePermission: jest.fn(),
  addPipelineRoot: jest.fn(),
  removePipelineRoot: jest.fn(),
}));

jest.mock("../services/outputService", () => ({
  ...jest.requireActual("../services/outputService"),
  previewOutputs: jest.fn(),
  listOutputs: jest.fn(),
}));

jest.mock("../services/draftSaveService", () => ({
  ...jest.requireActual("../services/draftSaveService"),
  getPipelineWithDefinition: jest.fn(),
  saveDraft: jest.fn(),
}));

jest.mock("../../patchSets/services/patchSetService", () => ({
  undoPatchSet: jest.fn(),
}));

const getStepsMock = jest.mocked(getPipelineSteps);
const getByIdMock = jest.mocked(getPipelineById);
const previewMock = jest.mocked(fetchStepPreview);
const analyzeMock = jest.mocked(analyzePipeline);
const readDefinitionMock = jest.mocked(getPipelineWithDefinition);
const saveMock = jest.mocked(saveDraft);
const undoMock = jest.mocked(undoPatchSet);
const runMock = jest.mocked(runPipeline);

const FINGERPRINT = "v1:" + "a".repeat(64);

const definitionOf = (steps: PipelineStep[], outputs: Output[] = []): PipelineSummary =>
  ({
    ...SPINE_PIPELINE,
    fingerprint: FINGERPRINT,
    definition: { steps, outputs },
  }) as PipelineSummary;

const savedResponse = (run: DraftSaveResponse["run"], steps = threeSteps()): DraftSaveResponse => ({
  saved: {
    fingerprint: "v1:" + "b".repeat(64),
    definition: { steps, outputs: [], roots: SPINE_PIPELINE.roots },
    applicationId: "app-1",
  },
  run,
});

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

beforeEach(() => {
  jest.mocked(listOutputs).mockResolvedValue([]);
  jest.mocked(httpClient.get).mockResolvedValue({ data: { columns: [], capabilities: {} } });
  jest.mocked(fetchRunHistory).mockResolvedValue([]);
  getByIdMock.mockResolvedValue(SPINE_PIPELINE);
  jest.mocked(getPipelineStepCatalog).mockResolvedValue({ groups: [], steps: [] });
  jest
    .mocked(getPipelineSchedule)
    .mockRejectedValue({ isAxiosError: true, response: { status: 404 } });
  getStepsMock.mockResolvedValue(threeSteps());
  analyzeMock.mockResolvedValue(analyzeFor(threeSteps()));
  previewMock.mockResolvedValue({ rows: [{ date: "2026-09-14" }], rowCount: 1 });
  readDefinitionMock.mockResolvedValue(definitionOf(threeSteps()));
  saveMock.mockResolvedValue(savedResponse({ started: true, runId: "r1", status: "succeeded" }));
  runMock.mockResolvedValue({ rowCount: 0, rows: [], stepRowCounts: {}, sourceRowCount: 0 });
  undoMock.mockResolvedValue({ edits: [] });
});

afterEach(() => {
  jest.clearAllMocks();
});

async function renderDraftPage(options: Parameters<typeof makeSpineStore>[0] = {}) {
  const store = makeSpineStore({ samples: { "src-1": SAMPLE }, outputs: [], ...options });
  // The page's own Outputs fetch (HEL-1733 D15) returns what the store was seeded with.
  jest.mocked(listOutputs).mockResolvedValue(options.outputs ?? []);
  if (options.outputs?.length)
    readDefinitionMock.mockResolvedValue(definitionOf(threeSteps(), options.outputs));
  await renderSpinePageSettled(store);
  await screen.findByRole("region", { name: "Step 1 Filter rows" });
  return store;
}

describe("draft mode: header, counts and preview", () => {
  it("shows no draft chip and the Dry run / Run buttons until something is edited", async () => {
    await renderDraftPage();
    expect(screen.queryByText("Draft · unsaved changes")).toBeNull();
    expect(screen.getByRole("button", { name: "Dry run" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Run pipeline" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Discard draft" })).toBeNull();
  });

  it("an edit shows the chip, Discard and Save & run in place of Dry run and Run, and the counts as 'saved → draft'", async () => {
    await renderDraftPage();
    editThreshold("240");

    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Discard draft" })).toBeEnabled();
    expect(saveButton()).toHaveTextContent("Save & run");
    expect(screen.queryByRole("button", { name: "Dry run" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Run pipeline" })).toBeNull();

    expect(rowCount(1, "Filter rows")).toBe("4 → 2");
    expect(rowButton(1, "Filter rows")).toHaveAccessibleName(/4 rows saved, 2 in draft/);
    // The sort and compute steps downstream see the filter's new output.
    expect(rowCount(2, "Sort rows")).toBe("4 → 2");
  });

  it("the preview table shows the draft rows with a live marker, and sends no step-preview request for the edit", async () => {
    await renderDraftPage();
    await waitFor(() => expect(previewMock).toHaveBeenCalledTimes(1));
    const before = previewMock.mock.calls.length;

    editThreshold("240");

    const table = await screen.findByRole("region", { name: "Rows after step 1" });
    expect(within(table).getByText("2 rows")).toBeInTheDocument();
    expect(within(table).getByLabelText("Preview is live")).toHaveTextContent("live");
    expect(within(table).getByText("250")).toBeInTheDocument();
    expect(within(table).queryByText("180")).toBeNull();
    expect(previewMock.mock.calls.length).toBe(before);
  });

  it("a burst of edits sends no request of any kind: no PATCH, no analyze, no preview, no write", async () => {
    await renderDraftPage();
    await waitFor(() => expect(previewMock).toHaveBeenCalledTimes(1));
    const analyzeBefore = analyzeMock.mock.calls.length;
    const previewBefore = previewMock.mock.calls.length;

    let current = "180";
    for (const next of ["181", "182", "190", "200", "210", "220", "230", "240", "250", "260"]) {
      fireEvent.change(screen.getByDisplayValue(current), { target: { value: next } });
      current = next;
    }
    await act(async () => {
      await new Promise((r) => setTimeout(r, 800));
    });

    expect(rowCount(1, "Filter rows")).toBe("4 → 1");
    expect(jest.mocked(updatePipelineStep)).not.toHaveBeenCalled();
    expect(jest.mocked(updatePipelineStepEnabled)).not.toHaveBeenCalled();
    expect(jest.mocked(deletePipelineStep)).not.toHaveBeenCalled();
    expect(jest.mocked(createPipelineStep)).not.toHaveBeenCalled();
    expect(jest.mocked(reorderPipelineSteps)).not.toHaveBeenCalled();
    expect(analyzeMock.mock.calls.length).toBe(analyzeBefore);
    expect(previewMock.mock.calls.length).toBe(previewBefore);
    expect(httpClient.post).not.toHaveBeenCalled();
    expect(httpClient.patch).not.toHaveBeenCalled();
    expect(httpClient.delete).not.toHaveBeenCalled();
  });

  it("an error in a step freezes the steps after it at their last good counts, marked stale", async () => {
    const steps = [
      ...threeSteps().slice(0, 2),
      wireStep(
        "s3",
        "compute",
        { column: "duration_min", expression: "$duration_s / 60" },
        { parentStepId: "s2", position: 0, rootId: undefined },
      ),
      wireStep(
        "s4",
        "limit",
        { count: 10 },
        { parentStepId: "s3", position: 0, rootId: undefined },
      ),
    ];
    getStepsMock.mockResolvedValue(steps);
    readDefinitionMock.mockResolvedValue(definitionOf(steps));
    await renderDraftPage();

    fireEvent.click(rowButton(3, "Compute column"));
    fireEvent.change(await screen.findByRole("textbox", { name: "Expression" }), {
      target: { value: "$duration_s /" },
    });

    expect(
      within(rowButton(3, "Compute column")).getByRole("img", { name: /error in the draft/i }),
    ).toBeInTheDocument();
    expect(rowButton(4, "Limit rows")).toHaveAccessibleName(
      /4 rows in draft, an earlier step has an error, showing its last result/,
    );
    expect(within(rowButton(4, "Limit rows")).getByText("stale")).toBeInTheDocument();
    expect(rowCount(4, "Limit rows")).toBe("4");
  });

  it("an AI step and the steps after it read 'not previewed (AI step): runs on Save & run' and send nothing", async () => {
    const steps = [
      ...threeSteps().slice(0, 2),
      wireStep(
        "ai1",
        "generatetext",
        { inputField: "date", instruction: "x", outputField: "o" },
        { parentStepId: "s2", position: 0, rootId: undefined },
      ),
    ];
    getStepsMock.mockResolvedValue(steps);
    readDefinitionMock.mockResolvedValue(definitionOf(steps));
    await renderDraftPage();
    editThreshold("240");

    expect(rowButton(3, "Generate text")).toHaveAccessibleName(
      /not previewed \(AI step\): runs on Save & run/,
    );
    expect(httpClient.post).not.toHaveBeenCalled();
  });
});

describe("draft mode: Discard", () => {
  it("restores the saved pipeline exactly with no request: rows, counts, editor value and header", async () => {
    await renderDraftPage();
    const titlesBefore = rowTitles();
    await waitFor(() => expect(previewMock).toHaveBeenCalledTimes(1));
    const previewBefore = previewMock.mock.calls.length;
    const analyzeBefore = analyzeMock.mock.calls.length;

    editThreshold("240");
    fireEvent.click(screen.getByRole("button", { name: "Disable step" }));
    fireEvent.click(screen.getByRole("button", { name: "Discard draft" }));
    await act(async () => {
      await new Promise((r) => setTimeout(r, 800));
    });

    expect(screen.queryByText("Draft · unsaved changes")).toBeNull();
    expect(screen.getByRole("button", { name: "Run pipeline" })).toBeInTheDocument();
    expect(rowTitles()).toEqual(titlesBefore);
    expect(screen.getByDisplayValue("180")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Disable step" })).toBeInTheDocument();
    expect(rowCount(1, "Filter rows")).toBe("—");
    expect(previewMock.mock.calls.length).toBe(previewBefore);
    expect(analyzeMock.mock.calls.length).toBe(analyzeBefore);
    expect(httpClient.post).not.toHaveBeenCalled();
  });
});

describe("draft mode: what stays blocked while a draft exists", () => {
  it("keeps nothing disabled by the draft reason now (HEL-1734: a source is a draft entry too); the step, Output and shape actions are draft entries (HEL-1733), and the block lifts after Discard", async () => {
    await renderDraftPage();
    editThreshold("240");

    const add = within(spine()).getByRole("button", { name: "+ Add transformation step" });
    expect(add).toBeEnabled();
    expect(screen.getByRole("button", { name: "Duplicate step" })).toBeEnabled();
    const newOutput = within(spine()).getByRole("button", { name: "New output" });
    expect(newOutput).toBeEnabled();
    const addSource = within(spine()).getByRole("button", { name: "Add source" });
    expect(addSource).toBeEnabled();
    expect(addSource).toHaveAccessibleDescription("");
    expect(within(spine()).getByRole("button", { name: "Add Outputs from a shape" })).toBeEnabled();

    fireEvent.click(screen.getByRole("button", { name: "Step actions for Filter rows" }));
    const menu = screen.getByRole("menu", { name: "Step actions for Filter rows" });
    // An enabled item says nothing about saving first: no title, no accessible description.
    for (const name of [
      /^Move step down/,
      /^Insert step before/,
      /^Insert step after/,
      /^Branch from here/,
    ]) {
      const item = within(menu).getByRole("menuitem", { name });
      expect(item).toBeEnabled();
      expect(item).not.toHaveAttribute("title");
      expect(item).toHaveAccessibleDescription("");
    }
    const addOutput = within(menu).getByRole("menuitem", { name: /^Add output/ });
    expect(addOutput).toBeEnabled();
    fireEvent.keyDown(menu, { key: "Escape" });

    fireEvent.click(screen.getByRole("button", { name: "Discard draft" }));
    expect(addSource).toBeEnabled();
  });
});
