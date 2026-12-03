import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import {
  chooseHeaderAction,
  findStepRow,
  stepRow,
  stubDialogMethods,
} from "./pipelineMobileTestKit";
import {
  fetchRunHistory,
  getPipelineById,
  getPipelineSteps,
  createPipelineStep,
  analyzePipeline,
  getPipelineSchedule,
  getPipelineShapeCatalog,
  getPipelineStepCatalog,
  expandPipelineShape,
  removePipelineRoot,
} from "../services/pipelineService";
import type { PipelineSummary } from "../types/pipelineStep";
import type { ExpandPipelineShapeResponse } from "../types/pipelineShape";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
  makeStore,
  renderDetailPage,
  renderDetailPageSettled,
  openPipelineActionsMenu,
  singleRowCatalogEntry,
} from "../test/PipelineDetailPageFixtures";

jest.mock("../services/pipelineService", () =>
  require("../test/PipelineDetailPageMockFactories").pipelineServiceMock(),
);
const fetchRunHistoryMock = jest.mocked(fetchRunHistory);
const getPipelineByIdMock = jest.mocked(getPipelineById);
const getPipelineStepsMock = jest.mocked(getPipelineSteps);
const createPipelineStepMock = jest.mocked(createPipelineStep);
const analyzePipelineMock = jest.mocked(analyzePipeline);
const getPipelineScheduleMock = jest.mocked(getPipelineSchedule);
const getPipelineShapeCatalogMock = jest.mocked(getPipelineShapeCatalog);
const getPipelineStepCatalogMock = jest.mocked(getPipelineStepCatalog);
const expandPipelineShapeMock = jest.mocked(expandPipelineShape);
const removePipelineRootMock = jest.mocked(removePipelineRoot);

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

describe("PipelineDetailPage 'Start from a shape' (HEL-402)", () => {
  beforeAll(() => {
    stubDialogMethods();
  });

  beforeEach(() => {
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
    getPipelineShapeCatalogMock.mockResolvedValue([singleRowCatalogEntry]);
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  // HEL-336 defect guard, at the page level: a mid-loop per-step create
  // failure stops the loop, keeps the already-created step, closes the
  // picker, and surfaces a visible toast naming the partial count — never a
  // silent drop.
  it("a mid-loop step-create failure keeps already-created steps and pushes a partial-apply toast", async () => {
    getPipelineStepsMock.mockResolvedValue([]);
    const expansions: ExpandPipelineShapeResponse = {
      steps: [
        { clientId: "step-0", kind: "aggregate", config: { groupBy: [], aggregations: [] } },
        { clientId: "step-1", kind: "limit", config: { count: 1 }, parentStepId: "step-0" },
      ],
    };
    expandPipelineShapeMock.mockResolvedValueOnce(expansions);
    createPipelineStepMock
      .mockResolvedValueOnce({
        id: "seeded-step-1",
        pipelineId: "pipe-1",
        position: 0,
        type: "aggregate",
        config: { groupBy: [], aggregations: [] },
        createdAt: "",
        updatedAt: "",
      })
      .mockRejectedValueOnce(new Error("Request failed with status code 500"));

    const store = makeStore();
    await renderDetailPageSettled("pipe-1", store);

    await screen.findByRole("button", { name: "Pipeline actions" });
    chooseHeaderAction("Add Outputs from a shape");
    fireEvent.click(await screen.findByText("Single row"));
    fireEvent.change(screen.getByRole("textbox", { name: "Mode" }), {
      target: { value: "aggregate" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Add steps" }));

    // Only the first step is created — the second (limit) is never attempted.
    await waitFor(() => {
      expect(createPipelineStepMock).toHaveBeenCalledTimes(2);
    });
    expect(stepRow(/Group & aggregate/i)).toBeInTheDocument();

    // A visible toast reports the partial application.
    await waitFor(() => {
      const toasts = store.getState().toasts.items;
      expect(toasts).toHaveLength(1);
      expect(toasts[0].variant).toBe("error");
      expect(toasts[0].message).toMatch(/1 of 2 entries were added/i);
    });

    // The picker closes even on a partial failure (design.md Decision 6).
    expect(
      screen.queryByRole("dialog", { name: "Add Outputs from a shape" }),
    ).not.toBeInTheDocument();
  });

  it("a 422 from expand is shown inline and the picker stays open with no steps created", async () => {
    getPipelineStepsMock.mockResolvedValue([]);
    expandPipelineShapeMock.mockRejectedValueOnce({
      isAxiosError: true,
      response: {
        status: 422,
        data: { message: "single-row shape: missing required field 'measures'" },
      },
    });
    renderDetailPage();

    await screen.findByRole("button", { name: "Pipeline actions" });
    chooseHeaderAction("Add Outputs from a shape");
    fireEvent.click(await screen.findByText("Single row"));
    fireEvent.change(screen.getByRole("textbox", { name: "Mode" }), {
      target: { value: "aggregate" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Add steps" }));

    await waitFor(() => {
      expect(
        screen.getByText("single-row shape: missing required field 'measures'"),
      ).toBeInTheDocument();
    });
    expect(createPipelineStepMock).not.toHaveBeenCalled();
    expect(screen.getByRole("dialog", { name: "Add Outputs from a shape" })).toBeInTheDocument();
  });

  // HEL-912 (design.md Decision 1) — the skeptic-final-2 trunk-last-tail
  // gate this used to test is GONE at the page level too: a node with
  // several children just roots several lanes now, so the trigger stays
  // enabled even when the last primary-lane step already has a lane.
  it("'Add Outputs from a shape' stays enabled at the page level even once the last primary-lane step already has a lane", async () => {
    getPipelineStepsMock.mockResolvedValue([
      {
        id: "trunk-1",
        pipelineId: "pipe-1",
        position: 0,
        type: "select",
        config: { fields: [] },
        createdAt: "",
        updatedAt: "",
      },
      {
        id: "tail-1",
        pipelineId: "pipe-1",
        position: 1,
        parentStepId: "trunk-1",
        type: "limit",
        config: { count: 1 },
        createdAt: "",
        updatedAt: "",
      },
    ]);
    renderDetailPage();

    // Wait for the persisted trunk step to actually render before asserting
    // on the shape-picker button's disabled state -- the button with this
    // same accessible name exists in BOTH the empty-state and non-empty
    // layouts (only its class differs), so a bare `findByRole` can resolve
    // against the transient empty-state render before steps finish loading.
    await findStepRow(/Select fields/i);

    await openPipelineActionsMenu();
    expect(screen.getByRole("menuitem", { name: "Add Outputs from a shape" })).toBeEnabled();
  });
});

// HEL-968 task 9.3 — root removal (design.md D5, R7): removing a root
// removes its lane's Outputs from the rail and surfaces the placement
// count from the server's own response (AC2 second half).
describe("PipelineDetailPage — root removal (HEL-968)", () => {
  const twoRootPipeline: PipelineSummary = {
    ...defaultPipeline,
    roots: [
      { id: "root-1", dataSourceId: "src-1", dataSourceName: "Orders" },
      { id: "root-2", dataSourceId: "src-2", dataSourceName: "Shipments" },
    ],
  };

  beforeEach(() => {
    getPipelineByIdMock.mockResolvedValue(twoRootPipeline);
    getPipelineStepsMock.mockResolvedValue([]);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
    removePipelineRootMock.mockReset();
  });

  it("surfaces the server's exact removedStepCount/removedOutputCount on success", async () => {
    removePipelineRootMock.mockResolvedValue({ removedStepCount: 2, removedOutputCount: 3 });
    const store = makeStore();
    renderDetailPage("pipe-1", store);

    // Each source card's "Source actions" menu holds "Remove from pipeline".
    fireEvent.click(await screen.findByRole("button", { name: "Source actions for Shipments" }));
    await act(async () => {
      fireEvent.click(screen.getByRole("menuitem", { name: /Remove source Shipments/i }));
    });

    expect(removePipelineRootMock).toHaveBeenCalledWith("pipe-1", "root-2");
    await waitFor(() => {
      const toasts = store.getState().toasts.items;
      expect(toasts).toHaveLength(1);
      expect(toasts[0].message).toBe("Source removed: 2 steps, 3 Outputs removed.");
    });
  });

  // R7 phase 1's named refusals render verbatim -- never re-derived client-side.
  it("renders the server's named refusal (e.g. last root) rather than a generic failure", async () => {
    removePipelineRootMock.mockRejectedValue(
      axiosError(422, "Cannot remove the last root of a pipeline."),
    );
    const store = makeStore();
    renderDetailPage("pipe-1", store);

    // Each source card's "Source actions" menu holds "Remove from pipeline".
    fireEvent.click(await screen.findByRole("button", { name: "Source actions for Shipments" }));
    await act(async () => {
      fireEvent.click(screen.getByRole("menuitem", { name: /Remove source Shipments/i }));
    });

    await waitFor(() => {
      const toasts = store.getState().toasts.items;
      expect(toasts).toHaveLength(1);
      expect(toasts[0].message).toBe(
        "Failed to remove source: Cannot remove the last root of a pipeline.",
      );
    });
  });
});
