// HEL-1579: the desktop spine's editing behaviour -- adding / inserting / branching / reordering / removing /
// disabling / duplicating through spine rows and the row menu, the focused editor's save-on-selection-change
// (flush) rules, the preview table's freshness and ordering rules (design.md D7/D8), the creating-step guard, the
// steps-fetch failure state and the Output hooks. Each assertion that used to target a card or a river gap on
// desktop is recorded against its replacement here in the change's `test-migration.md`.
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import {
  analyzePipeline,
  deletePipelineStep,
  duplicatePipelineStep,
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
import type { PipelineStepCatalog } from "../types/pipelineStepCatalog";
import type { PipelineStep } from "../types/pipelineStep";
import { httpClient } from "../../../services/httpClient";
import {
  SPINE_PIPELINE,
  analyzeFor,
  makeSpineStore,
  renderSpinePageSettled,
  threeSteps,
  wireStep,
} from "./pipelineSpineTestKit";
import {
  spine,
  rowTitles,
  rowButton,
  openRowMenu,
} from "../test/PipelineDetailPageSpineEditingHelpers";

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

const getStepsMock = jest.mocked(getPipelineSteps);
const analyzeMock = jest.mocked(analyzePipeline);
const previewMock = jest.mocked(fetchStepPreview);
const updateStepMock = jest.mocked(updatePipelineStep);
const deleteMock = jest.mocked(deletePipelineStep);
const duplicateMock = jest.mocked(duplicatePipelineStep);
const reorderMock = jest.mocked(reorderPipelineSteps);
const enabledMock = jest.mocked(updatePipelineStepEnabled);
const runMock = jest.mocked(runPipeline);

const CATALOG: PipelineStepCatalog = {
  groups: [{ id: "filter-shape", label: "Filter & shape" }],
  steps: [
    {
      kind: "select",
      label: "Select fields",
      description: "Keep only the selected columns.",
      group: "filter-shape",
      authorable: true,
    },
    {
      kind: "limit",
      label: "Limit rows",
      description: "Keep only the first N rows.",
      group: "filter-shape",
      authorable: true,
    },
  ],
};

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

beforeEach(() => {
  jest.mocked(httpClient.get).mockResolvedValue({ data: { columns: [], capabilities: {} } });
  jest.mocked(fetchRunHistory).mockResolvedValue([]);
  jest.mocked(getPipelineById).mockResolvedValue(SPINE_PIPELINE);
  jest.mocked(getPipelineStepCatalog).mockResolvedValue(CATALOG);
  jest
    .mocked(getPipelineSchedule)
    .mockRejectedValue({ isAxiosError: true, response: { status: 404 } });
  getStepsMock.mockResolvedValue(threeSteps());
  analyzeMock.mockResolvedValue(analyzeFor(threeSteps()));
  previewMock.mockResolvedValue({ rows: [{ date: "2026-09-14" }], rowCount: 1 });
  updateStepMock.mockImplementation(async (stepId, config) => wireStep(stepId, "sort", config));
  deleteMock.mockResolvedValue(undefined);
  runMock.mockResolvedValue({ rowCount: 0, rows: [], stepRowCounts: {}, sourceRowCount: 0 });
});

afterEach(() => {
  jest.clearAllMocks();
});

describe("spine editing: reorder, remove, disable and duplicate", () => {
  it("Move down in the row menu reorders optimistically and sends the persisted ids only", async () => {
    reorderMock.mockResolvedValueOnce([
      wireStep("s2", "sort", { sortBy: [] }, { position: 0 }),
      wireStep("s1", "filter", { combinator: "and", conditions: [] }, { position: 1 }),
      wireStep("s3", "compute", { column: "c", expression: "1" }, { position: 2 }),
    ]);
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(
      within(openRowMenu("Filter rows")).getByRole("menuitem", {
        name: "Move step down in Sales CSV",
      }),
    );
    expect(rowTitles()).toEqual(["Sort rows", "Filter rows", "Compute column"]);
    expect(reorderMock).toHaveBeenCalledWith("pipe-1", ["s2", "s1", "s3"]);
  });

  it("disables Move up on the first row and Move down on the last", async () => {
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    const first = openRowMenu("Filter rows");
    expect(
      within(first).getByRole("menuitem", { name: "Move step up in Sales CSV" }),
    ).toBeDisabled();
    fireEvent.keyDown(first, { key: "Escape" });
    const last = openRowMenu("Compute column");
    expect(
      within(last).getByRole("menuitem", { name: "Move step down in Sales CSV" }),
    ).toBeDisabled();
  });

  it("a failed reorder reverts to the previous order and surfaces an error toast", async () => {
    reorderMock.mockRejectedValueOnce(new Error("Conflict"));
    const store = makeSpineStore();
    await renderSpinePageSettled(store);
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    const menu = openRowMenu("Filter rows");
    await act(async () => {
      fireEvent.click(within(menu).getByRole("menuitem", { name: "Move step down in Sales CSV" }));
    });
    expect(rowTitles()).toEqual(["Filter rows", "Sort rows", "Compute column"]);
    expect(store.getState().toasts.items.at(-1)?.message).toMatch(/failed to reorder/i);
  });

  it("Remove drops the step into the draft, selects its predecessor and shows the remaining rows (no DELETE)", async () => {
    await renderSpinePageSettled();
    fireEvent.click(rowButton(3, "Compute column"));
    await screen.findByRole("region", { name: "Step 3 Compute column" });
    fireEvent.click(screen.getByRole("button", { name: "Remove step" }));
    expect(rowTitles()).toEqual(["Filter rows", "Sort rows"]);
    expect(await screen.findByRole("region", { name: "Step 2 Sort rows" })).toBeInTheDocument();
    expect(deleteMock).not.toHaveBeenCalled();
    expect(rowButton(2, "Sort rows")).toHaveAttribute("aria-current", "true");
  });

  it("removing the first step selects the new first step", async () => {
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(screen.getByRole("button", { name: "Remove step" }));
    expect(await screen.findByRole("region", { name: "Step 1 Sort rows" })).toBeInTheDocument();
  });

  // The "a failed delete restores the step and emits exactly one error toast" case (HEL-535) is gone: a delete sends nothing
  // until Save & run (PipelineDetailPage.draftMode.test.tsx covers a refused save).

  it("Disable is a draft change: no request, mutes the row ('off') and flips the action to Enable", async () => {
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Disable step" }));
    });
    expect(enabledMock).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Enable step" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    expect(within(rowButton(1, "Filter rows")).getByText("off")).toBeInTheDocument();
    // A disabled step has no preview to fetch: the table says why instead of 422-ing.
    expect(
      screen.getByText("This step is off, so rows pass through unchanged."),
    ).toBeInTheDocument();
    expect(screen.getByText("Draft · unsaved changes")).toBeInTheDocument();
  });

  it("Duplicate resyncs from the server with the clone directly after the original, and selects it", async () => {
    const clone = wireStep("s1-clone", "filter", threeSteps()[0].config, {
      parentStepId: "s1",
      position: 0,
      rootId: undefined,
    });
    duplicateMock.mockResolvedValueOnce(clone);
    getStepsMock.mockResolvedValueOnce(threeSteps());
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    getStepsMock.mockResolvedValue([
      threeSteps()[0],
      clone,
      { ...threeSteps()[1], parentStepId: "s1-clone" } as PipelineStep,
      threeSteps()[2],
    ]);
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Duplicate step" }));
    });
    expect(duplicateMock).toHaveBeenCalledWith("s1");
    await waitFor(() =>
      expect(rowTitles()).toEqual(["Filter rows", "Filter rows", "Sort rows", "Compute column"]),
    );
    expect(await screen.findByRole("region", { name: "Step 2 Filter rows" })).toBeInTheDocument();
  });

  it("a rejected duplicate surfaces the server's message in an error toast and leaves the rows unchanged", async () => {
    duplicateMock.mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 422, data: { message: "Step limit reached" } },
    });
    const store = makeSpineStore();
    await renderSpinePageSettled(store);
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Duplicate step" }));
    });
    expect(rowTitles()).toEqual(["Filter rows", "Sort rows", "Compute column"]);
    expect(store.getState().toasts.items.at(-1)?.message).toContain("Step limit reached");
  });
});

// HEL-1631: this group pinned the HEL-1579 D7 save-on-selection-change rules (a pending debounced PATCH is flushed when the
// editor unmounts, a flushed save that fails marks the row, the debounced save still fires on its own). Edits now live in the
// client-only draft, so there is nothing to flush or reject: what must still hold is that an edit is never lost when the
// selection changes, that it shows in the editor and the spine summary, and that no request is ever made for it.
describe("spine editing: edits survive selection changes (HEL-1631, replaces design.md D7)", () => {
  beforeEach(() => {
    jest.useFakeTimers();
  });
  afterEach(() => {
    jest.useRealTimers();
  });

  /** Types a limit-style edit into the first step's editor: the filter value box. */
  async function editFilterValue(value: string) {
    const input = await screen.findByDisplayValue("180");
    fireEvent.change(input, { target: { value } });
  }

  async function settle() {
    await act(async () => {
      await Promise.resolve();
    });
  }

  it("selecting another step right after an edit loses nothing and sends nothing", async () => {
    await renderSpinePageSettled();
    await editFilterValue("240");
    fireEvent.click(rowButton(2, "Sort rows"));
    await settle();
    await act(async () => {
      jest.advanceTimersByTime(2000);
    });
    expect(updateStepMock).not.toHaveBeenCalled();
    fireEvent.click(rowButton(1, "Filter rows"));
    expect(await screen.findByDisplayValue("240")).toBeInTheDocument();
  });

  it("re-selecting the edited step shows the draft value (editor and spine summary), and a later edit keeps it", async () => {
    await renderSpinePageSettled();
    await editFilterValue("240");
    fireEvent.click(rowButton(2, "Sort rows"));
    await settle();
    fireEvent.click(rowButton(1, "Filter rows"));
    expect(await screen.findByDisplayValue("240")).toBeInTheDocument();
    expect(within(spine()).getByText("duration_s ≥ 240")).toBeInTheDocument();
    // A later edit (the combinator) must carry the earlier value, not revert it to the saved config.
    fireEvent.click(screen.getByRole("button", { name: /ANY/ }));
    await act(async () => {
      jest.advanceTimersByTime(2000);
    });
    expect(screen.getByDisplayValue("240")).toBeInTheDocument();
    expect(updateStepMock).not.toHaveBeenCalled();
  });

  it("an edit followed by Remove sends neither a PATCH nor a DELETE; Discard brings the step and its saved value back", async () => {
    await renderSpinePageSettled();
    await editFilterValue("240");
    fireEvent.click(screen.getByRole("button", { name: "Remove step" }));
    await settle();
    await act(async () => {
      jest.advanceTimersByTime(1000);
    });
    expect(updateStepMock).not.toHaveBeenCalled();
    expect(deleteMock).not.toHaveBeenCalled();
    expect(rowTitles()).toEqual(["Sort rows", "Compute column"]);

    fireEvent.click(screen.getByRole("button", { name: "Discard draft" }));
    expect(rowTitles()).toEqual(["Filter rows", "Sort rows", "Compute column"]);
    expect(screen.queryByDisplayValue("180")).toBeNull();
    fireEvent.click(rowButton(1, "Filter rows"));
    expect(await screen.findByDisplayValue("180")).toBeInTheDocument();
  });

  it("no request fires on its own, however long the user waits after an edit", async () => {
    await renderSpinePageSettled();
    await editFilterValue("300");
    await act(async () => {
      jest.advanceTimersByTime(5000);
    });
    expect(updateStepMock).not.toHaveBeenCalled();
    expect(previewMock).toHaveBeenCalledTimes(1);
  });
});
