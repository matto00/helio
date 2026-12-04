import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import { chooseHeaderAction, stubDialogMethods } from "./pipelineMobileTestKit";
import {
  runPipeline,
  fetchRunHistory,
  getPipelineById,
  getPipelineSteps,
  updatePipeline,
  updatePipelineStep,
  createPipelineStep,
  deletePipelineStep,
  analyzePipeline,
  getPipelineSchedule,
  getPipelineStepCatalog,
  listPipelinePermissions,
} from "../services/pipelineService";
import type { PipelineSummary } from "../types/pipelineStep";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
  makeStore,
  renderDetailPage,
  openPipelineActionsMenu,
} from "../test/PipelineDetailPageFixtures";

jest.mock("../services/pipelineService", () =>
  require("../test/PipelineDetailPageMockFactories").pipelineServiceMock(),
);

const runPipelineMock = jest.mocked(runPipeline);
const fetchRunHistoryMock = jest.mocked(fetchRunHistory);
const getPipelineByIdMock = jest.mocked(getPipelineById);
const getPipelineStepsMock = jest.mocked(getPipelineSteps);
const updatePipelineMock = jest.mocked(updatePipeline);
const updatePipelineStepMock = jest.mocked(updatePipelineStep);
const createPipelineStepMock = jest.mocked(createPipelineStep);
const deletePipelineStepMock = jest.mocked(deletePipelineStep);
const analyzePipelineMock = jest.mocked(analyzePipeline);
const getPipelineScheduleMock = jest.mocked(getPipelineSchedule);
const getPipelineStepCatalogMock = jest.mocked(getPipelineStepCatalog);
const listPipelinePermissionsMock = jest.mocked(listPipelinePermissions);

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

describe("PipelineDetailPage", () => {
  beforeAll(() => {
    // jsdom doesn't implement HTMLDialogElement.showModal — stub it for the run-history modal and the step sheet.
    stubDialogMethods();
  });

  beforeEach(() => {
    runPipelineMock.mockResolvedValue({
      rowCount: 0,
      rows: [],
      stepRowCounts: {},
      sourceRowCount: 0,
    });
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    getPipelineStepsMock.mockResolvedValue([]);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
    deletePipelineStepMock.mockResolvedValue(undefined);
    updatePipelineMock.mockResolvedValue(defaultPipeline);
    updatePipelineStepMock.mockResolvedValue({
      id: "step-1",
      pipelineId: "pipe-1",
      position: 0,
      type: "select",
      config: { fields: [] },
      createdAt: "",
      updatedAt: "",
    });
    createPipelineStepMock.mockResolvedValue({
      id: "step-uuid-new",
      pipelineId: "pipe-1",
      position: 0,
      type: "select",
      config: { fields: [] },
      createdAt: "",
      updatedAt: "",
    });
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("meta bar does not crash when lastRunRowCount is undefined", () => {
    // Simulates old Redux state (e.g. demo data) where the field is absent at
    // runtime. Cast bypasses TypeScript so we can test the JS-level guard.
    // The loose-equality guard (!= null) must protect against both null and undefined.
    const store = makeStore([], {
      currentPipeline: {
        id: "pipe-1",
        name: "Test Pipeline",
        roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Test Source" }],
        outputDataTypeName: "TestType",
        lastRunStatus: "succeeded",
        lastRunAt: "2026-05-01T10:00:00Z",
        lastRunRowCount: undefined,
      } as unknown as PipelineSummary,
      currentPipelineStatus: "succeeded",
    });
    // Should not throw — this was the regression introduced by using !== null
    expect(() => renderDetailPage("pipe-1", store)).not.toThrow();
    // Meta bar is present (lastRunAt is non-null) but row-count item is absent
    expect(screen.getByLabelText("Last run metadata")).toBeInTheDocument();
    expect(screen.queryByText("Rows written:")).not.toBeInTheDocument();
  });
});

// ── HEL-719 — Share lives in the page's single header actions menu ────────

describe("PipelineDetailPage — Share menu item (HEL-719)", () => {
  const ownedPipeline: PipelineSummary = { ...defaultPipeline, ownerId: "user-1" };

  beforeAll(() => {
    // jsdom doesn't implement HTMLDialogElement.showModal — stub it for the run-history modal and the step sheet.
    stubDialogMethods();
  });

  beforeEach(() => {
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(ownedPipeline);
    getPipelineStepsMock.mockResolvedValue([]);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
    listPipelinePermissionsMock.mockResolvedValue([]);
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("is present in the actions menu when the current user owns the pipeline", async () => {
    const store = makeStore([], { currentPipeline: ownedPipeline }, "user-1");
    renderDetailPage("pipe-1", store);
    await openPipelineActionsMenu();
    expect(screen.getByRole("menuitem", { name: "Share" })).toBeInTheDocument();
  });

  it("is absent from the actions menu when the current user does not own the pipeline", async () => {
    const store = makeStore([], { currentPipeline: ownedPipeline }, "someone-else");
    renderDetailPage("pipe-1", store);
    await openPipelineActionsMenu();
    expect(screen.queryByRole("menuitem", { name: "Share" })).not.toBeInTheDocument();
  });

  it("opens the share dialog when activated", async () => {
    const store = makeStore([], { currentPipeline: ownedPipeline }, "user-1");
    renderDetailPage("pipe-1", store);
    await openPipelineActionsMenu();
    fireEvent.click(screen.getByRole("menuitem", { name: "Share" }));
    expect(screen.getByRole("dialog", { name: /share/i })).toBeInTheDocument();
  });
});

// ── Task 8.2/8.3 — footer's pinned vs. overflow action split (design.md D7) ─

describe("PipelineDetailPage — pinned footer actions + header actions menu", () => {
  beforeAll(() => {
    // jsdom doesn't implement HTMLDialogElement.showModal — stub it for the run-history modal and the step sheet.
    stubDialogMethods();
  });

  beforeEach(() => {
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    getPipelineStepsMock.mockResolvedValue([]);
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
  });

  it("Dry run and Run pipeline are plain, always-visible buttons — not inside any menu", async () => {
    renderDetailPage();
    expect(await screen.findByRole("button", { name: "Dry run" })).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "Run pipeline" })).toBeInTheDocument();
  });

  it("Run history is reachable only through the Runs tab — not a button, and not an actions menu item", async () => {
    renderDetailPage();
    expect(screen.queryByRole("button", { name: "Run history" })).not.toBeInTheDocument();
    await openPipelineActionsMenu();
    expect(screen.queryByRole("menuitem", { name: "Run history" })).not.toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "Runs" })).toBeInTheDocument();
  });

  // HEL-908 task 8.2 — `PipelinePreviewModal` was deleted, superseded by
  // per-Output previews (the Output editor sheet / Outputs rail thumbnails);
  // "Preview" no longer exists as a header action.
  it("does not offer a 'Preview' action -- PipelinePreviewModal was deleted", async () => {
    renderDetailPage();
    await openPipelineActionsMenu();
    expect(screen.queryByRole("menuitem", { name: "Preview" })).not.toBeInTheDocument();
  });
});

// ── Task 4.4 — loading state ─────────────────────────────────────────────────

describe("PipelineDetailPage loading state", () => {
  beforeEach(() => {
    fetchRunHistoryMock.mockResolvedValue([]);
    // Never-resolving promise keeps the component in "loading" state
    getPipelineByIdMock.mockReturnValue(new Promise<never>(() => {}));
    getPipelineStepsMock.mockReturnValue(new Promise<never>(() => {}));
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("shows loading indicator while currentPipelineStatus is loading", () => {
    // currentPipeline: null → conditional dispatch fires → pending sets "loading"
    const store = makeStore([], {
      currentPipelineStatus: "idle",
      currentPipeline: null,
    });
    renderDetailPage("pipe-1", store);
    expect(screen.getByLabelText("Loading pipeline")).toBeInTheDocument();
  });

  it("does not render pipeline content while loading", () => {
    const store = makeStore([], {
      currentPipelineStatus: "idle",
      currentPipeline: null,
    });
    renderDetailPage("pipe-1", store);
    expect(screen.queryByText("Run pipeline")).not.toBeInTheDocument();
  });

  it("renders a header band and steps skeletons instead of a bare spinner (HEL-528)", () => {
    const store = makeStore([], {
      currentPipelineStatus: "idle",
      currentPipeline: null,
    });
    const { container } = renderDetailPage("pipe-1", store);
    expect(container.querySelectorAll(".ui-skeleton").length).toBeGreaterThan(0);
    expect(container.querySelector(".pipeline-detail-page__skeleton-header")).toBeInTheDocument();
    expect(container.querySelector(".pipeline-detail-page__river")).toBeInTheDocument();
    // The retired river layout's header and footer bands are not mimicked any more.
    expect(container.querySelector(".pipeline-detail-header")).not.toBeInTheDocument();
    expect(container.querySelector(".pipeline-detail-page__footer-region")).not.toBeInTheDocument();
  });
});

// ── Task 4.5 — error state ───────────────────────────────────────────────────

describe("PipelineDetailPage error state", () => {
  beforeEach(() => {
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    getPipelineStepsMock.mockResolvedValue([]);
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("shows error message when currentPipelineStatus is failed", () => {
    // currentPipeline: null + status "failed" → fetch effect skips (guards on "failed"),
    // and the "failed" guard in render returns the error element immediately.
    const store = makeStore([], {
      currentPipelineStatus: "failed",
      currentPipelineError: "Failed to load pipeline.",
      currentPipeline: null,
    });
    renderDetailPage("pipe-1", store);
    expect(screen.getByRole("alert")).toBeInTheDocument();
    expect(screen.getByText("Failed to load pipeline.")).toBeInTheDocument();
  });

  it("does not render pipeline editor on failure", () => {
    const store = makeStore([], {
      currentPipelineStatus: "failed",
      currentPipelineError: "Something went wrong",
      currentPipeline: null,
    });
    renderDetailPage("pipe-1", store);
    expect(screen.queryByText("Run pipeline")).not.toBeInTheDocument();
  });

  // HEL-539 (task 5.6) — a 404 (RLS-denied or genuinely missing pipeline)
  // renders a distinct not-found state: no Retry action, and copy that
  // doesn't assert the pipeline was deleted (true under both causes).
  it("a 404 fetch failure renders no Retry action and does not assert deletion", async () => {
    getPipelineByIdMock.mockReset();
    getPipelineByIdMock.mockRejectedValueOnce(axiosError(404));
    const store = makeStore();

    renderDetailPage("pipe-1", store);

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Couldn't load this pipeline");
    expect(screen.queryByRole("button", { name: /retry/i })).not.toBeInTheDocument();
    // D7 — true under both causes (deleted OR no access), never an
    // unconditional "this pipeline was deleted" assertion.
    expect(alert).toHaveTextContent(/it may have been deleted, or you may not have access to it/i);
  });

  // HEL-539 — a 403 renders the distinct forbidden copy, also with no Retry.
  it("a 403 fetch failure renders no Retry action and distinct forbidden copy", async () => {
    getPipelineByIdMock.mockReset();
    getPipelineByIdMock.mockRejectedValueOnce(axiosError(403));
    const store = makeStore();

    renderDetailPage("pipe-1", store);

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Couldn't load this pipeline");
    expect(alert).toHaveTextContent("You don't have access to this pipeline.");
    expect(screen.queryByRole("button", { name: /retry/i })).not.toBeInTheDocument();
  });
});

// ── Task 4.6 — dirty-state detection ─────────────────────────────────────────

describe("PipelineDetailPage dirty-state detection", () => {
  beforeAll(() => {
    // jsdom doesn't implement HTMLDialogElement.showModal — stub it for the run-history modal and the step sheet.
    stubDialogMethods();
  });

  beforeEach(() => {
    analyzePipelineMock.mockResolvedValue(emptyAnalyzeResponse);
  });

  beforeEach(() => {
    fetchRunHistoryMock.mockResolvedValue([]);
    getPipelineByIdMock.mockResolvedValue(defaultPipeline);
    getPipelineStepsMock.mockResolvedValue([]);
    updatePipelineMock.mockResolvedValue(defaultPipeline);
  });

  afterEach(() => {
    jest.clearAllMocks();
  });

  it("Save and Cancel buttons are not visible when name matches original", async () => {
    renderDetailPage("pipe-1");
    // Wait for the component to settle after effects
    await act(async () => {});
    expect(screen.queryByLabelText("Save pipeline")).not.toBeInTheDocument();
    expect(screen.queryByLabelText("Cancel changes")).not.toBeInTheDocument();
  });

  it("Save and Cancel appear when output name is edited to differ from loaded name", async () => {
    renderDetailPage("pipe-1");
    await act(async () => {});

    // Click the output name button to enter edit mode
    await screen.findByRole("button", { name: "Pipeline actions" });
    chooseHeaderAction("Rename");

    const input = screen.getByRole("textbox", { name: "Pipeline name" });
    fireEvent.change(input, { target: { value: "Changed Name" } });
    fireEvent.blur(input);

    await waitFor(() => {
      expect(screen.getByLabelText("Save pipeline")).toBeInTheDocument();
      expect(screen.getByLabelText("Cancel changes")).toBeInTheDocument();
    });
  });

  it("Save and Cancel disappear when name is restored to original", async () => {
    renderDetailPage("pipe-1");
    await act(async () => {});

    await screen.findByRole("button", { name: "Pipeline actions" });
    chooseHeaderAction("Rename");

    const input = screen.getByRole("textbox", { name: "Pipeline name" });
    fireEvent.change(input, { target: { value: "Changed Name" } });
    fireEvent.blur(input);

    await waitFor(() => expect(screen.getByLabelText("Save pipeline")).toBeInTheDocument());

    chooseHeaderAction("Rename");
    const input2 = screen.getByRole("textbox", { name: "Pipeline name" });
    fireEvent.change(input2, { target: { value: defaultPipeline.name } });
    fireEvent.blur(input2);

    await waitFor(() => {
      expect(screen.queryByLabelText("Save pipeline")).not.toBeInTheDocument();
    });
  });
});
