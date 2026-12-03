// HEL-1579: the desktop spine's editing behaviour -- adding / inserting / branching / reordering / removing /
// disabling / duplicating through spine rows and the row menu, the focused editor's save-on-selection-change
// (flush) rules, the preview table's freshness and ordering rules (design.md D7/D8), the creating-step guard, the
// steps-fetch failure state and the Output hooks. Each assertion that used to target a card or a river gap on
// desktop is recorded against its replacement here in the change's `test-migration.md`.
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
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
  runPipeline,
  updatePipelineStep,
} from "../services/pipelineService";
import type { PipelineStepCatalog } from "../types/pipelineStepCatalog";
import { httpClient } from "../../../services/httpClient";
import {
  SPINE_PIPELINE,
  analyzeFor,
  renderSpinePageSettled,
  threeSteps,
  wireStep,
} from "./pipelineSpineTestKit";
import {
  spine,
  rowTitles,
  rowButton,
  openRowMenu,
  pickFromPalette,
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
const createMock = jest.mocked(createPipelineStep);
const updateStepMock = jest.mocked(updatePipelineStep);
const deleteMock = jest.mocked(deletePipelineStep);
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

describe("spine editing: adding, inserting and branching", () => {
  const created = wireStep(
    "n1",
    "limit",
    { count: 10 },
    { parentStepId: "s3", position: 0, rootId: undefined },
  );

  it("'+ Add transformation step' appends through the palette, without a position, and selects the new step", async () => {
    createMock.mockResolvedValueOnce(created);
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(within(spine()).getByRole("button", { name: "+ Add transformation step" }));
    await pickFromPalette(/Limit rows/i);
    expect(rowTitles()).toEqual(["Filter rows", "Sort rows", "Compute column", "Limit rows"]);
    // The create resolves and swaps the temp id; the new step stays selected throughout.
    await waitFor(() =>
      expect(screen.getByRole("region", { name: "Step 4 Limit rows" })).toBeInTheDocument(),
    );
    await waitFor(() =>
      expect(createMock).toHaveBeenCalledWith(
        "pipe-1",
        "limit",
        expect.anything(),
        undefined,
        undefined,
        undefined,
        "root-1",
      ),
    );
  });

  it("follows a created step through the temp-id to server-id swap without falling back to the first step", async () => {
    createMock.mockResolvedValueOnce(created);
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    await waitFor(() => expect(previewMock).toHaveBeenCalledWith("pipe-1", "s1"));
    previewMock.mockClear();
    fireEvent.click(within(spine()).getByRole("button", { name: "+ Add transformation step" }));
    await pickFromPalette(/Limit rows/i);
    await waitFor(() =>
      expect(
        new URLSearchParams(screen.getByTestId("location-search").textContent ?? "").get("step"),
      ).toBe("n1"),
    );
    expect(rowButton(4, "Limit rows")).toHaveAttribute("aria-current", "true");
    // Never fell back to the default step in between: no preview was requested for s1.
    expect(previewMock.mock.calls.filter(([, id]) => id === "s1")).toHaveLength(0);
  });

  it("'Insert step before' on the first row inserts at position 0 and the new step ends up first", async () => {
    createMock.mockResolvedValueOnce({
      ...created,
      position: 0,
      parentStepId: undefined,
      rootId: "root-1",
      reparentedStepIds: ["s1"],
    } as unknown as Awaited<ReturnType<typeof createPipelineStep>>);
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(
      within(openRowMenu("Filter rows")).getByRole("menuitem", { name: "Insert step before" }),
    );
    await pickFromPalette(/Limit rows/i);
    await waitFor(() =>
      expect(createMock).toHaveBeenCalledWith(
        "pipe-1",
        "limit",
        expect.anything(),
        0,
        undefined,
        undefined,
        "root-1",
      ),
    );
    await waitFor(() =>
      expect(rowTitles()).toEqual(["Limit rows", "Filter rows", "Sort rows", "Compute column"]),
    );
  });

  it("'Insert step after' on a middle row anchors the create on that step and the new step ends up directly after it", async () => {
    createMock.mockResolvedValueOnce({
      ...created,
      position: 0,
      parentStepId: "s2",
      reparentedStepIds: ["s3"],
    } as unknown as Awaited<ReturnType<typeof createPipelineStep>>);
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(
      within(openRowMenu("Sort rows")).getByRole("menuitem", { name: "Insert step after" }),
    );
    await pickFromPalette(/Select fields/i);
    await waitFor(() =>
      expect(createMock).toHaveBeenCalledWith(
        "pipe-1",
        "select",
        expect.anything(),
        undefined,
        "s2",
        undefined,
        undefined,
      ),
    );
    await waitFor(() =>
      expect(rowTitles()).toEqual(["Filter rows", "Sort rows", "Limit rows", "Compute column"]),
    );
  });

  it("'Insert step after' on the last trunk row appends (no position, as '+ Add transformation step' does), and the new step is selected and last", async () => {
    createMock.mockResolvedValueOnce(created);
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(
      within(openRowMenu("Compute column")).getByRole("menuitem", { name: "Insert step after" }),
    );
    await pickFromPalette(/Limit rows/i);
    await waitFor(() =>
      expect(createMock).toHaveBeenCalledWith(
        "pipe-1",
        "limit",
        expect.anything(),
        undefined,
        undefined,
        undefined,
        "root-1",
      ),
    );
    await waitFor(() =>
      expect(rowTitles()).toEqual(["Filter rows", "Sort rows", "Compute column", "Limit rows"]),
    );
    await waitFor(() => expect(rowButton(4, "Limit rows")).toHaveAttribute("aria-current", "true"));
  });

  it("a failed create on the desktop spine shows the inline error in the new step's focused editor (recordCreateError)", async () => {
    createMock.mockRejectedValueOnce(new Error("Request failed with status code 500"));
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(
      within(openRowMenu("Compute column")).getByRole("menuitem", { name: "Insert step after" }),
    );
    await pickFromPalette(/Limit rows/i);
    expect(await screen.findByText("Failed to add step.")).toBeVisible();
  });

  it("offers Insert items only on root 0's trunk rows", async () => {
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    const first = openRowMenu("Filter rows");
    expect(within(first).getByRole("menuitem", { name: "Insert step before" })).toBeInTheDocument();
    expect(within(first).getByRole("menuitem", { name: "Insert step after" })).toBeInTheDocument();
    fireEvent.keyDown(first, { key: "Escape" });
    const middle = openRowMenu("Sort rows");
    expect(
      within(middle).queryByRole("menuitem", { name: "Insert step before" }),
    ).not.toBeInTheDocument();
    expect(within(middle).getByRole("menuitem", { name: "Insert step after" })).toBeInTheDocument();
  });

  it("'Branch from here' creates a lane step under the chosen step", async () => {
    createMock.mockReturnValueOnce(new Promise<never>(() => {}));
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(
      within(openRowMenu("Sort rows")).getByRole("menuitem", { name: "Branch from here" }),
    );
    await pickFromPalette(/Select fields/i);
    expect(await within(spine()).findByRole("group", { name: "Lane" })).toBeInTheDocument();
    await waitFor(() => expect(createMock).toHaveBeenCalled());
    expect(createMock.mock.calls[0].slice(0, 2)).toEqual(["pipe-1", "select"]);
    expect(createMock.mock.calls[0]).toContain("s2");
  });

  it("'Add output' on a row opens the Output sheet targeted at that step", async () => {
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(within(openRowMenu("Sort rows")).getByRole("menuitem", { name: "Add output" }));
    expect(await screen.findByRole("textbox", { name: "Name" })).toBeInTheDocument();
  });

  it("'+ Output' opens the Output sheet with no pre-chosen step", async () => {
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(screen.getByRole("button", { name: "New output" }));
    expect(await screen.findByRole("textbox", { name: "Name" })).toBeInTheDocument();
  });
});
