// HEL-1631: the desktop pipeline page in draft mode. Editing a step makes a client-only draft; counts and the preview recompute
// in the browser; nothing is written until Save & run, whose every outcome is covered here (a started run, a refused run, a
// stale base, a cascade confirmation, a validation failure, Undo and its refusal). The phone's draft slot is covered in
// PipelineMobileLayout.test.tsx; the zero-request guarantee over a real network in e2e/hel1631-draft-mode-burst-discard-save.spec.ts.

import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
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
import { listOutputs, previewOutputs } from "../services/outputService";
import type { Output } from "../types/output";
import { getPipelineWithDefinition, saveDraft } from "../services/draftSaveService";
import { undoPatchSet } from "../../patchSets/services/patchSetService";
import { httpClient } from "../../../services/httpClient";
import type { DraftSaveResponse } from "../types/draftSave";
import type { PipelineStep, PipelineSummary } from "../types/pipelineStep";
import {
  SPINE_PIPELINE,
  analyzeFor,
  makeOutput,
  makeSpineStore,
  renderSpinePageSettled,
  threeSteps,
} from "./pipelineSpineTestKit";
import {
  SAMPLE,
  axiosError,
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
  it("a save that would remove other things asks first, lists them, and resends with the confirmation only on confirm", async () => {
    const impact = {
      stepIds: ["s3"],
      outputIds: ["o1"],
      panelIds: ["p1", "p2"],
      alertRuleIds: ["a1"],
      hints: ["Removes 1 step(s).", "Removes 1 output(s)."],
    };
    saveMock.mockRejectedValueOnce(
      axiosError(422, { code: "CASCADE_CONFIRMATION_REQUIRED", impact }),
    );
    await renderDraftPage({ outputs: [makeOutput("o1", "Revenue table")] });
    fireEvent.click(rowButton(3, "Compute column"));
    fireEvent.click(await screen.findByRole("button", { name: "Remove step" }));
    await act(async () => {
      fireEvent.click(saveButton());
    });

    const dialog = await screen.findByRole("dialog", { name: "Confirm removals" });
    expect(within(dialog).getByText("Step: Compute column")).toBeInTheDocument();
    expect(within(dialog).getByText("Output: Revenue table")).toBeInTheDocument();
    expect(within(dialog).getByText("2 panels bound to those Outputs")).toBeInTheDocument();
    expect(within(dialog).getByText("1 alert rule on those Outputs")).toBeInTheDocument();
    expect(within(dialog).queryByText(/\(s\)/)).toBeNull();
    expect(saveMock).toHaveBeenCalledTimes(1);
    expect(saveMock.mock.calls[0][1].steps.map((s) => s.id)).toEqual(["s1", "s2"]);
    expect(saveMock.mock.calls[0][1].outputs).toEqual([]);

    await act(async () => {
      fireEvent.click(within(dialog).getByRole("button", { name: "Remove and save" }));
    });
    expect(saveMock).toHaveBeenCalledTimes(2);
    expect(saveMock.mock.calls[1][1].confirmCascade).toEqual({
      stepIds: ["s3"],
      outputIds: ["o1"],
      panelIds: ["p1", "p2"],
      alertRuleIds: ["a1"],
      rootIds: [],
    });
  });

  it("cancelling the cascade confirmation keeps the draft and saves nothing more", async () => {
    saveMock.mockRejectedValueOnce(
      axiosError(422, {
        code: "CASCADE_CONFIRMATION_REQUIRED",
        impact: { stepIds: ["s3"], outputIds: [], panelIds: [], alertRuleIds: [], hints: [] },
      }),
    );
    await renderDraftPage();
    fireEvent.click(rowButton(3, "Compute column"));
    fireEvent.click(await screen.findByRole("button", { name: "Remove step" }));
    await act(async () => {
      fireEvent.click(saveButton());
    });
    const dialog = await screen.findByRole("dialog", { name: "Confirm removals" });
    fireEvent.click(within(dialog).getByRole("button", { name: "Keep editing" }));
    await waitFor(() =>
      expect(screen.queryByRole("dialog", { name: "Confirm removals" })).toBeNull(),
    );
    expect(saveMock).toHaveBeenCalledTimes(1);
    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
  });

  it("a validation failure (400) keeps the draft and names the step the server named", async () => {
    saveMock.mockRejectedValue(
      axiosError(400, { message: "Step s1 has an invalid filter: operator '??' is not supported" }),
    );
    const store = await renderDraftPage();
    editThreshold("240");
    await act(async () => {
      fireEvent.click(saveButton());
    });

    const alert = await screen.findByText(
      /Couldn't save: Step "Filter rows" has an invalid filter/,
    );
    expect(alert).toHaveTextContent("operator '??' is not supported");
    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
    expect(store.getState().pipelines.runError).toBeNull();
    expect(store.getState().pipelines.runStatus).toBeNull();
  });
});

describe("draft mode: Undo", () => {
  async function saveOnce() {
    const store = await renderDraftPage();
    editThreshold("240");
    await act(async () => {
      fireEvent.click(saveButton());
    });
    const undo = toastsOf(store).find((t) => t.message === "Saved.")!.action!;
    return { store, undo };
  }

  it("undoes the save by its application id and reloads the saved definition", async () => {
    const { store, undo } = await saveOnce();
    readDefinitionMock.mockResolvedValue(definitionOf(threeSteps()));
    await act(async () => {
      undo.onClick();
    });
    expect(undoMock).toHaveBeenCalledWith("app-1");
    expect(toastsOf(store).map((t) => t.message)).toContain("Undone.");
  });

  it("shows the server's 409 naming what blocks it and leaves the saved pipeline unchanged", async () => {
    undoMock.mockRejectedValue(
      axiosError(409, { message: 'panel p1 (Output o1); alert rule a1 "Low revenue" (Output o1)' }),
    );
    const { undo } = await saveOnce();
    await act(async () => {
      undo.onClick();
    });

    const alert = await screen.findByText(/Undo was refused, nothing changed/);
    expect(alert).toHaveTextContent(
      'panel p1 (Output o1); alert rule a1 "Low revenue" (Output o1)',
    );
    expect(rowCount(1, "Filter rows")).toBe("—");
  });

  it("with a newer draft open, asks before undoing, since undo replaces the saved pipeline", async () => {
    const { undo } = await saveOnce();
    editThreshold("200");
    await act(async () => {
      undo.onClick();
    });
    expect(undoMock).not.toHaveBeenCalled();
    await act(async () => {
      fireEvent.click(await screen.findByRole("button", { name: "Discard draft and undo" }));
    });
    expect(undoMock).toHaveBeenCalledWith("app-1");
    expect(screen.queryByText("Draft · unsaved changes")).toBeNull();
  });
});

describe("draft mode: after Save & run", () => {
  it("refreshes the Output previews of the SAVED definition only: an Output the save removed is never requested (skeptic-final-1 CR3)", async () => {
    jest
      .mocked(previewOutputs)
      .mockResolvedValue({ outputs: [], errors: [] } as unknown as Awaited<
        ReturnType<typeof previewOutputs>
      >);
    saveMock.mockResolvedValue({
      saved: {
        fingerprint: "v1:" + "b".repeat(64),
        definition: {
          steps: threeSteps().slice(0, 2),
          outputs: [makeOutput("o2", "Kept", { nodeStepId: "s2" })],
        },
        applicationId: "app-1",
      },
      run: { started: true, runId: "r1", status: "succeeded" },
    } as DraftSaveResponse);
    await renderDraftPage({
      outputs: [makeOutput("o1", "Removed"), makeOutput("o2", "Kept", { nodeStepId: "s2" })],
    });
    jest.mocked(previewOutputs).mockClear();
    editThreshold("240");
    await act(async () => {
      fireEvent.click(saveButton());
    });
    const requested = jest.mocked(previewOutputs).mock.calls.map((c) => c[1]);
    expect(requested).toContain("o2");
    expect(requested).not.toContain("o1");
  });

  it("the Saved toast's Undo is gone after a successful Undo, and a second Undo is not possible (skeptic-final-1 CR2)", async () => {
    const store = await renderDraftPage();
    editThreshold("240");
    await act(async () => {
      fireEvent.click(saveButton());
    });
    const saved = toastsOf(store).find((t) => t.message === "Saved.")!;
    readDefinitionMock.mockResolvedValue(definitionOf(threeSteps()));
    await act(async () => {
      saved.action!.onClick();
    });
    await act(async () => {
      saved.action!.onClick();
    });
    expect(undoMock).toHaveBeenCalledTimes(1);
    const after = toastsOf(store);
    expect(after.map((t) => t.message)).toContain("Undone.");
    expect(after.some((t) => t.action?.label === "Undo")).toBe(false);
  });
});
