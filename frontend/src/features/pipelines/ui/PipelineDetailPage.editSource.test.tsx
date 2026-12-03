import { fireEvent, screen, waitFor } from "@testing-library/react";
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
} from "../services/pipelineService";
import type { PipelineSummary } from "../types/pipelineStep";
import type { ExpandPipelineShapeResponse } from "../types/pipelineShape";

// Source fixture shape — uses the same discriminated-union as production code.
import type { DataSource } from "../../sources/types/dataSource";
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

// ── HEL-260: Edit Source / Edit Type buttons ─────────────────────────────────

describe("PipelineDetailPage Edit Source / Edit Type buttons (HEL-260)", () => {
  const ownedSource: DataSource = {
    id: "src-1",
    name: "Test Source",
    type: "sql",
    createdAt: "",
    updatedAt: "",
    inferredSchema: [],
    config: {
      dialect: "postgresql",
      host: "h",
      port: 5432,
      database: "d",
      user: "u",
      password: "p",
      query: "SELECT 1",
    },
  };

  const pipelineWithOutputType: PipelineSummary = {
    id: "pipe-1",
    name: "Test Pipeline",
    roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Test Source" }],
    lastRunStatus: null,
    lastRunAt: null,
    lastRunRowCount: null,
  };

  beforeEach(() => {
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(pipelineWithOutputType);
    getPipelineStepsMock.mockResolvedValue([]);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("Edit source menu item is present when the bound source is in sources.items", async () => {
    const store = makeStore([ownedSource], { currentPipeline: pipelineWithOutputType });
    renderDetailPage("pipe-1", store);
    await openPipelineActionsMenu();
    expect(screen.getByRole("menuitem", { name: "Edit source" })).toBeInTheDocument();
  });

  it("Edit source menu item is absent when the bound source is not in sources.items", async () => {
    const store = makeStore([], { currentPipeline: pipelineWithOutputType });
    renderDetailPage("pipe-1", store);
    await openPipelineActionsMenu();
    expect(screen.queryByRole("menuitem", { name: "Edit source" })).not.toBeInTheDocument();
  });

  // Deep-links to the source itself now that `/sources/:id` exists. It used to
  // set `sources.selectedSourceId` and land on `/sources`, relying on that
  // page to resolve the selection — the page is a section overview now, so a
  // bare `/sources` would show the list rather than the source being edited.
  it("activating Edit source navigates to that source's detail route", async () => {
    const store = makeStore([ownedSource], { currentPipeline: pipelineWithOutputType });
    renderDetailPage("pipe-1", store);
    await openPipelineActionsMenu();
    fireEvent.click(screen.getByRole("menuitem", { name: "Edit source" }));
    expect(screen.getByText("Source Detail Page")).toBeInTheDocument();
    expect(screen.queryByText("Sources Page")).not.toBeInTheDocument();
  });

  // HEL-908 task 8.1 — "Edit type" (DataType-bound) was retired from the
  // header's actions menu, replaced by the Outputs-count/last-run-status
  // group; not gated on `dataTypes.items` ownership at all any more.
  it("does not offer an 'Edit type' action regardless of dataTypes.items ownership", async () => {
    const store = makeStore([], { currentPipeline: pipelineWithOutputType });
    renderDetailPage("pipe-1", store);
    await openPipelineActionsMenu();
    expect(screen.queryByRole("menuitem", { name: "Edit type" })).not.toBeInTheDocument();
  });

  // Shared-pipeline scenario: the current user has a pipeline-sharing grant
  // (or otherwise reaches a pipeline they don't own) but does not own the
  // bound source — the Edit source menu item must be absent, since pipeline
  // access confers no standing over the underlying DataSource.
  it("shared pipeline without source ownership shows no Edit source menu item", async () => {
    const sharedPipeline: PipelineSummary = {
      ...pipelineWithOutputType,
      ownerId: "someone-else",
    };
    const store = makeStore([], { currentPipeline: sharedPipeline });
    renderDetailPage("pipe-1", store);
    await openPipelineActionsMenu();
    expect(screen.queryByRole("menuitem", { name: "Edit source" })).not.toBeInTheDocument();
  });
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

  it("empty-state offers '+ Add step', and the actions menu 'Add Outputs from a shape'", async () => {
    getPipelineStepsMock.mockResolvedValue([]);
    renderDetailPage();

    expect(await screen.findByText(/^Add your first transformation step/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "+ Add step" })).toBeInTheDocument();
    // On the phone the shape picker is an item of the header's actions menu.
    await openPipelineActionsMenu();
    expect(screen.getByRole("menuitem", { name: "Add Outputs from a shape" })).toBeInTheDocument();
  });

  it("the add-step row and the actions menu's 'Add Outputs from a shape' both exist once steps exist", async () => {
    getPipelineStepsMock.mockResolvedValue([
      {
        id: "step-1",
        pipelineId: "pipe-1",
        position: 0,
        type: "select",
        config: { fields: [] },
        createdAt: "",
        updatedAt: "",
      },
    ]);
    renderDetailPage();

    expect(
      await screen.findByRole("button", { name: "+ Add transformation step" }),
    ).toBeInTheDocument();
    await openPipelineActionsMenu();
    expect(screen.getByRole("menuitem", { name: "Add Outputs from a shape" })).toBeInTheDocument();
  });

  it("selecting a shape, filling params, and submitting seeds a step card", async () => {
    getPipelineStepsMock.mockResolvedValue([]);
    const expansions: ExpandPipelineShapeResponse = {
      steps: [{ clientId: "step-0", kind: "aggregate", config: { groupBy: [], aggregations: [] } }],
    };
    expandPipelineShapeMock.mockResolvedValueOnce(expansions);
    createPipelineStepMock.mockResolvedValueOnce({
      id: "seeded-step-1",
      pipelineId: "pipe-1",
      position: 0,
      type: "aggregate",
      config: { groupBy: [], aggregations: [] },
      createdAt: "",
      updatedAt: "",
    });
    await renderDetailPageSettled();

    await screen.findByRole("button", { name: "Pipeline actions" });
    chooseHeaderAction("Add Outputs from a shape");
    fireEvent.click(await screen.findByText("Single row"));
    fireEvent.change(screen.getByRole("textbox", { name: "Mode" }), {
      target: { value: "aggregate" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Add steps" }));

    await waitFor(() => {
      expect(createPipelineStepMock).toHaveBeenCalledWith(
        "pipe-1",
        "aggregate",
        { groupBy: [], aggregations: [] },
        undefined,
        undefined,
        false,
        "root-1",
      );
    });
    // Seeded step renders through the unmodified OP_TYPES machinery —
    // "Group & aggregate" is OP_TYPES' label for the "aggregate" kind.
    await findStepRow(/Group & aggregate/i);
    expect(
      screen.queryByRole("dialog", { name: "Add Outputs from a shape" }),
    ).not.toBeInTheDocument();
  });

  it("appends seeded steps after an existing hand-authored step", async () => {
    getPipelineStepsMock.mockResolvedValue([
      {
        id: "existing-step",
        pipelineId: "pipe-1",
        position: 0,
        type: "select",
        config: { fields: [] },
        createdAt: "",
        updatedAt: "",
      },
    ]);
    const expansions: ExpandPipelineShapeResponse = {
      steps: [{ clientId: "step-0", kind: "aggregate", config: { groupBy: [], aggregations: [] } }],
    };
    expandPipelineShapeMock.mockResolvedValueOnce(expansions);
    createPipelineStepMock.mockResolvedValueOnce({
      id: "seeded-step-1",
      pipelineId: "pipe-1",
      position: 1,
      type: "aggregate",
      config: { groupBy: [], aggregations: [] },
      createdAt: "",
      updatedAt: "",
    });
    await renderDetailPageSettled();

    // Wait for the pre-existing step to render first — this ensures the
    // step list has settled into its non-empty layout before interacting
    // with it, avoiding a race with the async step-load re-render.
    await findStepRow(/Select fields/i);

    chooseHeaderAction("Add Outputs from a shape");
    fireEvent.click(await screen.findByText("Single row"));
    fireEvent.change(screen.getByRole("textbox", { name: "Mode" }), {
      target: { value: "aggregate" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Add steps" }));

    // Both the pre-existing step and the newly seeded step are present —
    // the existing step is not replaced (design.md Decision 3: append).
    await waitFor(() => {
      expect(stepRow(/Select fields/i)).toBeInTheDocument();
      expect(stepRow(/Group & aggregate/i)).toBeInTheDocument();
    });
  });
});
