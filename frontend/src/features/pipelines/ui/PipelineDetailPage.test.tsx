import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import {
  queryStepRow,
  queryStepSheet,
  stepRow,
  stepSheet,
  stubDialogMethods,
} from "./pipelineMobileTestKit";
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
} from "../services/pipelineService";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
  makeStore,
  renderDetailPage,
  renderDetailPageSettled,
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

  it("renders when route is /pipelines/:id", async () => {
    renderDetailPage();
    expect(await screen.findByText("Run pipeline")).toBeInTheDocument();
  });

  // Evaluation-1 cycle-2 CR6 -- the Steps/Outputs tab strip's ARIA tabs
  // pattern must be complete: each tab has an id + aria-controls pointing at
  // a real tabpanel with role="tabpanel" + aria-labelledby, and roving
  // tabindex keeps exactly one tab focusable at a time.
  // Evaluation-1 cycle-2 CR6, carried to the phone's Steps / Preview / Runs strip (HEL-1582): each tab has an id +
  // aria-controls pointing at a real tabpanel with role="tabpanel" + aria-labelledby, roving tabindex keeps
  // exactly one tab focusable at a time, and the arrow / Home / End keys move and select.
  it("Steps / Preview / Runs tabs wire a complete ARIA tabs pattern (CR6)", async () => {
    await renderDetailPageSettled();
    const stepsTab = screen.getByRole("tab", { name: "Steps" });
    const previewTab = screen.getByRole("tab", { name: "Preview" });
    const runsTab = screen.getByRole("tab", { name: "Runs" });

    expect(stepsTab).toHaveAttribute("aria-selected", "true");
    expect(stepsTab).toHaveAttribute("tabindex", "0");
    for (const other of [previewTab, runsTab]) {
      expect(other).toHaveAttribute("aria-selected", "false");
      expect(other).toHaveAttribute("tabindex", "-1");
    }

    const stepsPanelId = stepsTab.getAttribute("aria-controls");
    expect(stepsPanelId).toBeTruthy();
    const stepsPanel = document.getElementById(stepsPanelId!);
    expect(stepsPanel).toHaveAttribute("role", "tabpanel");
    expect(stepsPanel).toHaveAttribute("aria-labelledby", stepsTab.id);

    fireEvent.keyDown(stepsTab, { key: "ArrowRight" });
    expect(previewTab).toHaveAttribute("aria-selected", "true");
    expect(previewTab).toHaveAttribute("tabindex", "0");
    expect(previewTab).toHaveFocus();
    fireEvent.keyDown(previewTab, { key: "End" });
    expect(runsTab).toHaveAttribute("aria-selected", "true");
    fireEvent.keyDown(runsTab, { key: "ArrowRight" });
    expect(stepsTab).toHaveAttribute("aria-selected", "true");
    fireEvent.keyDown(stepsTab, { key: "ArrowLeft" });
    expect(runsTab).toHaveAttribute("aria-selected", "true");
    fireEvent.keyDown(runsTab, { key: "Home" });
    expect(stepsTab).toHaveAttribute("aria-selected", "true");
  });

  // F-105 regression — opening a pipeline that already has persisted steps
  // used to fire TWO identical /analyze requests on every open: the mount
  // effect's own immediate `analyzePipeline`, plus a second one ~300ms later
  // from the debounced re-analyze effect, which couldn't distinguish "steps
  // just got seeded from persistedSteps" from a genuine edit. Only one call
  // should happen, on mount, with no further call once the debounce window
  // elapses.
  it("fires analyzePipeline exactly once on open, not twice, when the pipeline already has persisted steps", async () => {
    getPipelineStepsMock.mockResolvedValue([
      {
        id: "step-persisted-1",
        pipelineId: "pipe-1",
        position: 0,
        type: "rename",
        config: { renames: {} },
        createdAt: "",
        updatedAt: "",
      },
    ]);

    jest.useFakeTimers();
    try {
      renderDetailPage();

      // Let the mount effect's fetches (steps, analyze) resolve and the
      // steps-seeded-from-persistedSteps render pass run.
      await act(async () => {
        await Promise.resolve();
        await Promise.resolve();
      });

      expect(analyzePipelineMock).toHaveBeenCalledTimes(1);

      // Advance well past the 300ms debounce window — the seeding
      // transition must not have queued a second, redundant call.
      await act(async () => {
        jest.advanceTimersByTime(500);
      });

      expect(analyzePipelineMock).toHaveBeenCalledTimes(1);
    } finally {
      jest.useRealTimers();
    }
  });

  // The in-page back-navigation link was removed — the top command bar's
  // section breadcrumb ("Data Pipelines / <name>") now handles that, and is
  // covered by App.test.tsx.

  // Task 2.3 — the mock multi-source chip bar was replaced with a read-only
  // display of the pipeline's bound source(s) as chips (HEL-1022: one chip
  // per `PipelineRoot`, not just `roots[0]`). The chip's display text comes
  // straight from `PipelineRoot.dataSourceName` — it never depends on
  // resolving a matching `sources.items` entry (that lookup only gates the
  // "Edit source" action), so no kind badge is asserted here.
  it("source card shows the pipeline's bound source name", async () => {
    const store = makeStore([
      {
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
      },
      {
        id: "src-2",
        name: "CSV Upload",
        type: "csv",
        createdAt: "",
        updatedAt: "",
        inferredSchema: [],
        config: { path: "uploads/test.csv" },
      },
    ]);
    await renderDetailPageSettled("pipe-1", store);
    // defaultPipeline.roots[0].dataSourceName === "Test Source" — the
    // unrelated "CSV Upload" source is not a root and is not shown.
    expect(screen.getByText("Test Source")).toBeInTheDocument();
    expect(screen.queryByText("CSV Upload")).not.toBeInTheDocument();
  });

  it("source card renders the root's own dataSourceName even when no matching source is found", async () => {
    const store = makeStore([]);
    await renderDetailPageSettled("pipe-1", store);
    expect(screen.getByText("Test Source")).toBeInTheDocument();
    // Not resolvable in the caller's own list: plain text, not an "Edit source" button.
    expect(screen.queryByRole("button", { name: "Edit source Test Source" })).toBeNull();
  });

  // HEL-969 (D3/task 6.4): `roots` is typed non-optional but arrives from the
  // network, so an empty array must render with no source name and never throw.
  it("does not throw and renders no source name when roots is empty", () => {
    const store = makeStore([], {
      currentPipeline: { ...defaultPipeline, roots: [] },
    });
    expect(() => renderDetailPage("pipe-1", store)).not.toThrow();
    expect(screen.queryByText("Test Source")).not.toBeInTheDocument();
  });

  it("empty state shows 'Add your first transformation step' when steps is empty", async () => {
    await renderDetailPageSettled();
    expect(screen.getByText(/^Add your first transformation step/)).toBeInTheDocument();
  });

  it("adding a step adds a row to the Steps list and opens it in the sheet", async () => {
    await renderDetailPageSettled();

    fireEvent.click(screen.getByRole("button", { name: "+ Add step" }));
    fireEvent.click(await screen.findByRole("option", { name: /Filter rows/i }));

    expect(stepRow(/Filter rows/i)).toBeInTheDocument();
    expect(within(stepSheet()).getByLabelText(/^Step 1 Filter rows$/)).toBeInTheDocument();
    expect(screen.queryByText(/^Add your first transformation step/)).not.toBeInTheDocument();
  });

  // HEL-386 evaluation-1.md change request 3 regression: a failed step-creation
  // POST must surface an error toast rather than silently keeping an
  // unpersisted temp step with no user feedback.
  it("a failed add-step POST pushes an error toast", async () => {
    createPipelineStepMock.mockRejectedValueOnce(new Error("Request failed with status code 404"));
    const store = makeStore();
    await renderDetailPageSettled("pipe-1", store);

    fireEvent.click(screen.getByRole("button", { name: "+ Add step" }));
    fireEvent.click(await screen.findByRole("option", { name: /Filter rows/i }));

    await waitFor(() => {
      const toasts = store.getState().toasts.items;
      expect(toasts).toHaveLength(1);
      expect(toasts[0].variant).toBe("error");
      expect(toasts[0].message).toMatch(/failed to add filter rows step/i);
    });
  });

  it("removing a step removes its row and closes its sheet", async () => {
    // HEL-1294 — a step is not editable while its create is in flight, so the never-persisted
    // (temp) step this test removes is the failed-create one: the create rejects and the kept
    // local step becomes editable again (its Remove button is the way out).
    createPipelineStepMock.mockRejectedValueOnce(new Error("Request failed with status code 500"));
    await renderDetailPageSettled();

    fireEvent.click(screen.getByRole("button", { name: "+ Add step" }));
    fireEvent.click(await screen.findByRole("option", { name: /Rename column/i }));

    // The created step is open in the sheet; once the create has failed its editor is enabled again.
    await waitFor(() => expect(stepSheet().querySelector("fieldset")).toBeEnabled());
    fireEvent.click(within(stepSheet()).getByRole("button", { name: "Remove step" }));

    expect(queryStepRow(/Rename column/i)).not.toBeInTheDocument();
    expect(queryStepSheet()).not.toBeInTheDocument();
    expect(screen.getByText(/^Add your first transformation step/)).toBeInTheDocument();
    // A never-persisted (temp) step has no backend row, so no DELETE is issued.
    expect(deletePipelineStepMock).not.toHaveBeenCalled();
  });

  // HEL-1109 (design.md D3, pipeline-ai-step-authoring spec) — an AI step's
  // create is deferred until its config first becomes complete.
  describe("deferred create for AI step kinds (HEL-1109)", () => {
    it("adding an analyzewithai step issues no create request and renders as an editable draft", async () => {
      await renderDetailPageSettled();

      fireEvent.click(screen.getByRole("button", { name: "+ Add step" }));
      fireEvent.click(await screen.findByRole("option", { name: /Analyze with AI/i }));

      expect(stepRow(/Analyze with AI/i)).toBeInTheDocument();
      const sheet = stepSheet();
      expect(within(sheet).getByLabelText(/^Step 1 Analyze with AI$/)).toBeInTheDocument();
      expect(within(sheet).getByText(/draft.*not yet saved/i)).toBeInTheDocument();
      expect(sheet.querySelector("fieldset")).toBeEnabled();
      expect(createPipelineStepMock).not.toHaveBeenCalled();
    });

    it("convertformat (config-tolerant) still creates immediately with its seed config, unaffected", async () => {
      createPipelineStepMock.mockResolvedValueOnce({
        id: "cf-1",
        pipelineId: "pipe-1",
        position: 0,
        type: "convertformat",
        config: { field: "" },
        createdAt: "",
        updatedAt: "",
      });
      await renderDetailPageSettled();

      fireEvent.click(screen.getByRole("button", { name: "+ Add step" }));
      fireEvent.click(await screen.findByRole("option", { name: /Convert format/i }));

      await waitFor(() => {
        expect(createPipelineStepMock).toHaveBeenCalledWith(
          "pipe-1",
          "convertformat",
          { field: "" },
          undefined,
          undefined,
          undefined,
          "root-1",
        );
      });
    });
  });
});
