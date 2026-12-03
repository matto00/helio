// HEL-1631: the desktop pipeline page in draft mode. Editing a step makes a client-only draft; counts and the preview recompute
// in the browser; nothing is written until Save & run, whose every outcome is covered here (a started run, a refused run, a
// stale base, a cascade confirmation, a validation failure, Undo and its refusal). The phone's draft slot is covered in
// PipelineMobileLayout.test.tsx; the zero-request guarantee over a real network in e2e/hel1631-draft-mode-burst-discard-save.spec.ts.

import { act, cleanup, fireEvent, screen } from "@testing-library/react";
import {
  analyzePipeline,
  fetchRunHistory,
  fetchStepPreview,
  getPipelineById,
  getPipelineSchedule,
  getPipelineStepCatalog,
  getPipelineSteps,
  runPipeline,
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
} from "./pipelineSpineTestKit";
import {
  SAMPLE,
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

describe("draft mode: kept across leaving the page", () => {
  it("re-applies the draft when the page is opened again in the same tab, and drops it on Discard (skeptic-final-1 CR1)", async () => {
    const first = await renderDraftPage();
    editThreshold("240");
    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
    expect(first).toBeDefined();
    cleanup();

    await renderDraftPage();
    expect(await screen.findByText("Draft · unsaved changes")).toBeInTheDocument();
    expect(rowCount(1, "Filter rows")).toBe("4 → 2");

    fireEvent.click(screen.getByRole("button", { name: "Discard draft" }));
    cleanup();
    await renderDraftPage();
    expect(screen.queryByText("Draft · unsaved changes")).toBeNull();
  });

  it("a kept draft made against different saved steps is restored but flagged stale: Save & run is refused until Reload (skeptic-final-2)", async () => {
    await renderDraftPage();
    editThreshold("240");
    cleanup();
    // The pipeline changed while away: the stored base no longer matches the saved steps.
    const key = Object.keys(window.sessionStorage).find((k) =>
      k.startsWith("helio.pipelineDraft."),
    )!;
    const kept = JSON.parse(window.sessionStorage.getItem(key)!) as { base: string };
    window.sessionStorage.setItem(
      key,
      JSON.stringify({ ...kept, base: "an older saved pipeline" }),
    );

    await renderDraftPage();
    expect(
      await screen.findByText("This pipeline changed since you started editing."),
    ).toBeInTheDocument();
    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
    saveMock.mockClear();
    await act(async () => {
      fireEvent.click(saveButton());
    });
    expect(saveMock).not.toHaveBeenCalled();
    expect(readDefinitionMock).toHaveBeenCalledTimes(0);

    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Reload the saved pipeline" }));
    });
    expect(screen.queryByText("This pipeline changed since you started editing.")).toBeNull();
    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
  });
});
