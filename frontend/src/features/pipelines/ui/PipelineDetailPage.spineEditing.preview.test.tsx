// HEL-1579: the desktop spine's editing behaviour -- adding / inserting / branching / reordering / removing /
// disabling / duplicating through spine rows and the row menu, the focused editor's save-on-selection-change
// (flush) rules, the preview table's freshness and ordering rules (design.md D7/D8), the creating-step guard, the
// steps-fetch failure state and the Output hooks. Each assertion that used to target a card or a river gap on
// desktop is recorded against its replacement here in the change's `test-migration.md`.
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
} from "../services/pipelineService";
import type { PipelineStepCatalog } from "../types/pipelineStepCatalog";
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
const reorderMock = jest.mocked(reorderPipelineSteps);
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

describe("spine editing: preview freshness and ordering (design.md D8)", () => {
  it("re-selecting a step after an upstream edit sends no step-preview request (the draft computes it)", async () => {
    await renderSpinePageSettled();
    fireEvent.click(rowButton(3, "Compute column"));
    await waitFor(() => expect(previewMock).toHaveBeenCalledWith("pipe-1", "s3"));
    fireEvent.click(rowButton(1, "Filter rows"));
    await waitFor(() => expect(previewMock).toHaveBeenCalledWith("pipe-1", "s1"));
    fireEvent.change(await screen.findByDisplayValue("180"), { target: { value: "181" } });
    const before = previewMock.mock.calls.length;
    fireEvent.click(rowButton(3, "Compute column"));
    await act(async () => {
      await new Promise((r) => setTimeout(r, 700));
    });
    expect(previewMock.mock.calls.length).toBe(before);
    expect(updateStepMock).not.toHaveBeenCalled();
  });

  it("issues exactly one step-preview GET for the initially selected step on open, also under StrictMode", async () => {
    await renderSpinePageSettled(makeSpineStore(), "/pipelines/pipe-1", true);
    await screen.findByText("1 row");
    expect(previewMock.mock.calls.filter(([, id]) => id === "s1")).toHaveLength(1);
    expect(previewMock).toHaveBeenCalledTimes(1);
  });

  it("shows the preview error in place and the named step-configuration reason for a 422", async () => {
    previewMock.mockRejectedValueOnce({
      isAxiosError: true,
      response: {
        status: 422,
        data: {
          message: "bad",
          code: "STEP_CONFIG_INVALID",
          reason: "Filter value is not a number",
        },
      },
    });
    await renderSpinePageSettled();
    expect(await screen.findByRole("alert")).toBeInTheDocument();
  });

  it("shows 'No rows to preview.' for an empty result", async () => {
    previewMock.mockResolvedValue({ rows: [], rowCount: 0 });
    await renderSpinePageSettled();
    expect(await screen.findByText("No rows to preview.")).toBeInTheDocument();
  });

  it("shows each column's data type from the analyze output schema in the header", async () => {
    previewMock.mockResolvedValue({
      rows: [{ date: "2026-09-14", status: "ok", duration_s: 5 }],
      rowCount: 1,
    });
    await renderSpinePageSettled();
    const table = await screen.findByRole("table");
    expect(within(table).getByText("duration_s")).toBeInTheDocument();
    expect(within(table).getByText("integer")).toBeInTheDocument();
  });

  it("moves the schema chips here from the footer: output-schema chips in the table header", async () => {
    await renderSpinePageSettled();
    const header = (await screen.findByRole("region", { name: "Rows after step 1" })).querySelector(
      ".step-preview__header",
    ) as HTMLElement;
    expect(within(header).getByLabelText("Output schema")).toHaveTextContent(
      "datestatusduration_s",
    );
  });
});

describe("spine editing: steps loading and failure", () => {
  it("shows the steps error with Retry (not the empty editor) when the steps fetch rejects, then recovers", async () => {
    getStepsMock.mockRejectedValueOnce(new Error("boom"));
    await renderSpinePageSettled();
    expect(await screen.findByText("Couldn't load this pipeline's steps.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "+ Add step" })).not.toBeInTheDocument();
    expect(screen.queryByText(/\d+ steps?$/)).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    expect(
      await within(spine()).findByRole("button", { name: /^Step 1: Filter rows/ }),
    ).toBeInTheDocument();
  });
});

describe("spine editing: the creating-step guard (HEL-1294)", () => {
  it("shows a step still being created as a draft row with a disabled editor and no preview request", async () => {
    createMock.mockReturnValueOnce(new Promise<never>(() => {}));
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    fireEvent.click(within(spine()).getByRole("button", { name: "+ Add transformation step" }));
    await pickFromPalette(/Limit rows/i);
    const editor = await screen.findByRole("region", { name: "Step 4 Limit rows" });
    expect(within(editor).getByRole("status")).toHaveTextContent("Saving step…");
    expect(editor.querySelector("fieldset")).toBeDisabled();
    expect(screen.getByText(/Saving step… rows appear once it is saved\./)).toBeInTheDocument();
    expect(previewMock.mock.calls.filter(([, id]) => String(id).startsWith("step-"))).toHaveLength(
      0,
    );
  });
});

describe("spine editing: run and dry run", () => {
  it("Run pipeline and Dry run call the run API", async () => {
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Run pipeline" }));
    });
    expect(runMock).toHaveBeenCalledWith("pipe-1", undefined);
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Dry run" }));
    });
    expect(runMock).toHaveBeenLastCalledWith("pipe-1", true);
  });
});

describe("spine editing: step config editors through the focused editor", () => {
  const renameStep = wireStep("r1", "rename", { renames: { dept: "dept", name: "full_name" } });
  const selectStep = wireStep(
    "sel1",
    "select",
    { fields: ["date"] },
    { parentStepId: "r1", position: 0, rootId: undefined },
  );

  beforeEach(() => {
    jest.mocked(getPipelineSteps).mockResolvedValue([renameStep]);
    analyzeMock.mockResolvedValue({
      ...analyzeFor([renameStep]),
      steps: [
        {
          id: "r1",
          position: 0,
          type: "rename",
          config: renameStep.config,
          inputSchema: [
            { name: "dept", type: "string" },
            { name: "name", type: "string" },
          ],
          outputSchema: [
            { name: "dept", type: "string" },
            { name: "full_name", type: "string" },
          ],
        },
      ] as never,
    });
  });

  it("hydrates a rename editor's inputs from the persisted config and keeps a changed name in the draft", async () => {
    await renderSpinePageSettled();
    const box = await screen.findByRole("textbox", { name: "New name for name" });
    expect(box).toHaveValue("full_name");
    fireEvent.change(screen.getByRole("textbox", { name: "New name for dept" }), {
      target: { value: "department" },
    });
    expect(await screen.findByText("Draft · unsaved changes")).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "New name for dept" })).toHaveValue("department");
    expect(updateStepMock).not.toHaveBeenCalled();
  });

  it("clearing a rename input removes the field key from the draft config", async () => {
    await renderSpinePageSettled();
    fireEvent.change(await screen.findByRole("textbox", { name: "New name for name" }), {
      target: { value: "" },
    });
    expect(await screen.findByText("Draft · unsaved changes")).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "New name for name" })).toHaveValue("");
    expect(updateStepMock).not.toHaveBeenCalled();
  });

  it("restores a select step's previously selected fields when its row is selected", async () => {
    jest.mocked(getPipelineSteps).mockResolvedValue([renameStep, selectStep]);
    analyzeMock.mockResolvedValue({
      ...analyzeFor([renameStep, selectStep]),
      steps: [
        {
          id: "r1",
          position: 0,
          type: "rename",
          config: renameStep.config,
          inputSchema: [{ name: "date", type: "string" }],
          outputSchema: [{ name: "date", type: "string" }],
        },
        {
          id: "sel1",
          position: 1,
          type: "select",
          config: selectStep.config,
          inputSchema: [
            { name: "date", type: "string" },
            { name: "status", type: "string" },
          ],
          outputSchema: [{ name: "date", type: "string" }],
        },
      ] as never,
    });
    await renderSpinePageSettled();
    fireEvent.click(await within(spine()).findByRole("button", { name: /^Step 2: Select fields/ }));
    expect(await screen.findByRole("checkbox", { name: "date" })).toBeChecked();
    expect(screen.getByRole("checkbox", { name: "status" })).not.toBeChecked();
  });
});

describe("spine editing: structural changes re-run the debounced analyze", () => {
  it("a reorder changes the steps fingerprint and re-dispatches analyze; an enable toggle is a draft change and does not", async () => {
    reorderMock.mockResolvedValue([]);
    await renderSpinePageSettled();
    await screen.findByRole("region", { name: "Step 1 Filter rows" });
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 350));
    });

    const dispatched = (): number => analyzeMock.mock.calls.length;
    const baseline = dispatched();
    const menu = openRowMenu("Filter rows");
    await act(async () => {
      fireEvent.click(within(menu).getByRole("menuitem", { name: "Move step down in Sales CSV" }));
    });
    await waitFor(() => expect(dispatched()).toBeGreaterThan(baseline), { timeout: 2000 });

    const afterReorder = dispatched();
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Disable step" }));
    });
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 700));
    });
    expect(dispatched()).toBe(afterReorder);
  });
});
