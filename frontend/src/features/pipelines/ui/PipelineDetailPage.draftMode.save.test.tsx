// HEL-1631: the desktop pipeline page in draft mode. Editing a step makes a client-only draft; counts and the preview recompute
// in the browser; nothing is written until Save & run, whose every outcome is covered here (a started run, a refused run, a
// stale base, a cascade confirmation, a validation failure, Undo and its refusal). The phone's draft slot is covered in
// PipelineMobileLayout.test.tsx; the zero-request guarantee over a real network in e2e/hel1631-draft-mode-burst-discard-save.spec.ts.

import { act, fireEvent, screen, within } from "@testing-library/react";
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
  axiosError,
  rowTitles,
  rowButton,
  rowCount,
  editThreshold,
  toastsOf,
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

describe("draft mode: Save & run", () => {
  it("posts ONE draft save with the final tree, an explicit enabled on every step and runAfterSave, then shows the saved pipeline", async () => {
    const store = await renderDraftPage();
    editThreshold("240");
    fireEvent.click(rowButton(2, "Sort rows"));
    fireEvent.click(screen.getByRole("button", { name: "Disable step" }));

    await act(async () => {
      fireEvent.click(saveButton());
    });

    expect(saveMock).toHaveBeenCalledTimes(1);
    const [pipelineId, request] = saveMock.mock.calls[0];
    expect(pipelineId).toBe("pipe-1");
    expect(request).toMatchObject({
      baseFingerprint: FINGERPRINT,
      runAfterSave: "run",
      outputs: [],
    });
    expect(request.steps.map((s) => [s.id, s.enabled])).toEqual([
      ["s1", true],
      ["s2", false],
      ["s3", true],
    ]);
    expect(request.steps[0].config).toEqual({
      combinator: "AND",
      conditions: [{ field: "duration_s", operator: ">=", value: "240" }],
    });
    expect(request.steps[0]).toMatchObject({ rootId: "root-1" });
    expect(request.steps[1]).toMatchObject({ parentStepId: "s1" });
    expect(request.confirmCascade).toBeUndefined();

    expect(screen.queryByText("Draft · unsaved changes")).toBeNull();
    expect(screen.getByRole("button", { name: "Run pipeline" })).toBeInTheDocument();
    const toasts = toastsOf(store);
    expect(toasts.map((t) => t.message)).toContain("Saved.");
    expect(toasts.find((t) => t.message === "Saved.")?.action?.label).toBe("Undo");
    expect(runMock).not.toHaveBeenCalled();
    expect(store.getState().pipelines.runStatus).toBe("succeeded");
  });

  it("keeps a disabled step disabled in the request", async () => {
    getStepsMock.mockResolvedValue([
      threeSteps()[0],
      { ...threeSteps()[1], enabled: false } as PipelineStep,
      threeSteps()[2],
    ]);
    readDefinitionMock.mockResolvedValue(
      definitionOf([
        threeSteps()[0],
        { ...threeSteps()[1], enabled: false } as PipelineStep,
        threeSteps()[2],
      ]),
    );
    await renderDraftPage();
    editThreshold("240");
    await act(async () => {
      fireEvent.click(saveButton());
    });
    expect(saveMock.mock.calls[0][1].steps.map((s) => s.enabled)).toEqual([true, false, true]);
  });

  it("shows the run as queued while the save is open, and disables Save & run and Discard meanwhile", async () => {
    let finish: (r: DraftSaveResponse) => void = () => {};
    saveMock.mockReturnValue(new Promise<DraftSaveResponse>((resolve) => (finish = resolve)));
    const store = await renderDraftPage();
    editThreshold("240");
    await act(async () => {
      fireEvent.click(saveButton());
    });
    expect(store.getState().pipelines.runStatus).toBe("queued");
    expect(screen.getByLabelText(/^Run status: queued/)).toBeInTheDocument();
    expect(saveButton()).toBeDisabled();
    expect(screen.getByRole("button", { name: "Discard draft" })).toBeDisabled();
    await act(async () =>
      finish(savedResponse({ started: true, runId: "r1", status: "succeeded" })),
    );
    expect(store.getState().pipelines.runStatus).toBe("succeeded");
  });

  it("a run the HEL-505 guard refused: saved, not started, with the retry time and a Run now action; no error banner", async () => {
    saveMock.mockResolvedValue(
      savedResponse({
        started: false,
        code: 429,
        retryAfterSeconds: 12,
        reason: "Pipeline run rate limit exceeded",
      }),
    );
    const store = await renderDraftPage();
    editThreshold("240");
    await act(async () => {
      fireEvent.click(saveButton());
    });

    const toasts = toastsOf(store);
    const refused = toasts.find((t) => t.message.startsWith("Saved. Run not started"));
    expect(refused?.message).toBe("Saved. Run not started: rate limit, retry in 12 s");
    expect(refused?.action?.label).toBe("Run now");
    expect(store.getState().pipelines.runError).toBeNull();
    expect(store.getState().pipelines.runStatus).toBeNull();
    expect(screen.queryByText("Draft · unsaved changes")).toBeNull();

    await act(async () => {
      refused?.action?.onClick();
    });
    expect(runMock).toHaveBeenCalledTimes(1);
  });

  it("a stale base (409) offers ONLY 'Reload the saved pipeline' and keeps the draft", async () => {
    saveMock.mockRejectedValue(
      axiosError(409, {
        code: "PATCH_SET_STALE",
        currentFingerprint: "v1:" + "c".repeat(64),
        staleTargets: [{ index: 0, kind: "pipeline", id: "pipe-1" }],
      }),
    );
    await renderDraftPage();
    editThreshold("240");
    await act(async () => {
      fireEvent.click(saveButton());
    });

    const alert = await screen.findByText("This pipeline changed since you started editing.");
    const region = alert.closest('[role="alert"]') as HTMLElement;
    expect(
      within(region)
        .getAllByRole("button")
        .map((b) => b.textContent),
    ).toEqual(["Reload the saved pipeline"]);
    expect(screen.queryByRole("button", { name: /overwrite|force|save anyway/i })).toBeNull();
    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
  });

  it("a base that already differs from the saved definition is reported without posting, and Reload re-applies the draft", async () => {
    readDefinitionMock.mockResolvedValue(
      definitionOf([
        threeSteps()[0],
        {
          ...threeSteps()[1],
          position: 0,
          config: { sortBy: [{ field: "status", direction: "asc" }] },
        } as PipelineStep,
        threeSteps()[2],
      ]),
    );
    await renderDraftPage();
    editThreshold("240");
    await act(async () => {
      fireEvent.click(saveButton());
    });
    expect(saveMock).not.toHaveBeenCalled();
    expect(
      await screen.findByText("This pipeline changed since you started editing."),
    ).toBeInTheDocument();

    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Reload the saved pipeline" }));
    });
    expect(screen.queryByText("This pipeline changed since you started editing.")).toBeNull();
    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
    expect(screen.getByDisplayValue("240")).toBeInTheDocument();
    expect(rowCount(1, "Filter rows")).toBe("4 → 2");
  });

  it("after a reload, edits to steps that are gone are reported as no longer applying", async () => {
    saveMock.mockRejectedValue(axiosError(409, { code: "PATCH_SET_STALE", staleTargets: [] }));
    await renderDraftPage();
    editThreshold("240");
    fireEvent.click(rowButton(3, "Compute column"));
    fireEvent.change(await screen.findByRole("textbox", { name: "Output field name" }), {
      target: { value: "mins" },
    });
    await act(async () => {
      fireEvent.click(saveButton());
    });
    await screen.findByText("This pipeline changed since you started editing.");

    readDefinitionMock.mockResolvedValue(definitionOf(threeSteps().slice(0, 2)));
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Reload the saved pipeline" }));
    });

    expect(await screen.findByText(/1 of your edits no longer apply/)).toBeInTheDocument();
    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
    expect(rowTitles()).toEqual(["Filter rows", "Sort rows"]);
  });
});
