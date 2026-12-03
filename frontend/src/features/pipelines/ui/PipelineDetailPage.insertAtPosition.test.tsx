import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import {
  chooseHeaderAction,
  chooseStepAction,
  findStepRow,
  openStepSheet,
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
  fetchStepPreview,
  getPipelineSchedule,
  getPipelineStepCatalog,
  reorderPipelineSteps,
} from "../services/pipelineService";
import type { PipelineStep } from "../types/pipelineStep";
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
const fetchStepPreviewMock = jest.mocked(fetchStepPreview);
const getPipelineScheduleMock = jest.mocked(getPipelineSchedule);
const getPipelineStepCatalogMock = jest.mocked(getPipelineStepCatalog);
const reorderPipelineStepsMock = jest.mocked(reorderPipelineSteps);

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

  // HEL-410 (design.md Decisions 5-6) — the gap "insert step here" affordance:
  // page-local `handleInsertStep` generalizes the append-only `handleAddStep`
  // to splice at an arbitrary list index and pass `position` on the create
  // call; `handleAddStep` delegates to it with `steps.length` and omits
  // `position` so the append wire payload stays byte-identical. Tasks 3.1/3.3.
  describe("insert-at-position (HEL-410)", () => {
    const persistedRename: PipelineStep = {
      id: "x1",
      pipelineId: "pipe-1",
      position: 0,
      type: "rename",
      config: { renames: {} },
      createdAt: "",
      updatedAt: "",
    };
    const persistedFilter: PipelineStep = {
      id: "y1",
      pipelineId: "pipe-1",
      position: 1,
      type: "filter",
      config: { combinator: "AND", conditions: [] },
      createdAt: "",
      updatedAt: "",
    };
    const persistedCast: PipelineStep = {
      id: "new-step-1",
      pipelineId: "pipe-1",
      position: 0,
      type: "cast",
      config: { casts: {} },
      createdAt: "",
      updatedAt: "",
    };

    function stepLabels(container: HTMLElement): string[] {
      return Array.from(container.querySelectorAll(".spine-row__title")).map(
        (el) => el.textContent ?? "",
      );
    }

    beforeEach(() => {
      getPipelineStepsMock.mockResolvedValue([persistedRename, persistedFilter]);
    });

    it("inserting before the first step renders the new row first and calls the service with position 0", async () => {
      createPipelineStepMock.mockResolvedValueOnce(persistedCast);
      const { container } = renderDetailPage();
      await findStepRow(/Rename column/i);

      // The first row's sheet offers "Insert step before" (the gap above it); every row offers "Insert step after".
      openStepSheet(/Rename column/i);
      chooseStepAction("Insert step before");
      fireEvent.click(await screen.findByRole("option", { name: /Cast type/i }));

      // Optimistic — renders immediately, before the POST settles.
      expect(stepLabels(container)).toEqual(["Cast type", "Rename column", "Filter rows"]);

      await waitFor(() => {
        expect(createPipelineStepMock).toHaveBeenCalledWith(
          "pipe-1",
          "cast",
          { casts: {} },
          0,
          undefined,
          undefined,
          "root-1",
        );
      });
    });

    it("inserting between two steps renders the new row in the middle and anchors the create on the preceding persisted step", async () => {
      createPipelineStepMock.mockResolvedValueOnce({ ...persistedCast, position: 1 });
      const { container } = renderDetailPage();
      await findStepRow(/Rename column/i);

      openStepSheet(/Rename column/i);
      chooseStepAction("Insert step after");
      fireEvent.click(await screen.findByRole("option", { name: /Cast type/i }));

      expect(stepLabels(container)).toEqual(["Rename column", "Cast type", "Filter rows"]);

      await waitFor(() => {
        expect(createPipelineStepMock).toHaveBeenCalledWith(
          "pipe-1",
          "cast",
          { casts: {} },
          // HEL-1345 D11: a gap insert anchors on the preceding persisted step (x1), not on a
          // lane index, so the server's splice-after-x1 no longer depends on index agreement.
          undefined,
          "x1",
          undefined,
          undefined,
        );
      });
    });

    it("the append path (bottom add-step control) still calls the service without a position argument", async () => {
      const { container } = renderDetailPage();
      await findStepRow(/Rename column/i);

      fireEvent.click(screen.getByRole("button", { name: "+ Add transformation step" }));
      fireEvent.click(await screen.findByRole("option", { name: /Limit rows/i }));

      expect(stepLabels(container)).toEqual(["Rename column", "Filter rows", "Limit rows"]);

      await waitFor(() => {
        expect(createPipelineStepMock).toHaveBeenCalledWith(
          "pipe-1",
          "limit",
          expect.anything(),
          undefined,
          undefined,
          undefined,
          "root-1",
        );
      });
    });

    it("a failed insert keeps the optimistic temp step in place and surfaces an error toast", async () => {
      createPipelineStepMock.mockRejectedValueOnce(new Error("Conflict"));
      const store = makeStore();
      const { container } = await renderDetailPageSettled("pipe-1", store);
      await findStepRow(/Rename column/i);

      openStepSheet(/Rename column/i);
      chooseStepAction("Insert step before");
      fireEvent.click(await screen.findByRole("option", { name: /Cast type/i }));

      expect(stepLabels(container)).toEqual(["Cast type", "Rename column", "Filter rows"]);

      await waitFor(() => {
        const toasts = store.getState().toasts.items;
        expect(toasts).toHaveLength(1);
        expect(toasts[0].variant).toBe("error");
        expect(toasts[0].message).toMatch(/failed to add cast type step/i);
      });
      // Temp step stays visible (kept, not rolled back) — the existing
      // append-failure convention, unchanged by the generalization to insert.
      expect(stepLabels(container)).toEqual(["Cast type", "Rename column", "Filter rows"]);
    });

    it("an insert changes stepsFingerprint and the existing debounced analyze re-dispatches", async () => {
      // HEL-1345 D5 — the insert no longer resyncs the whole list from `getPipelineSteps`; it
      // applies the create response's own delta, so the server's post-insert truth is expressed
      // through the create mock (a spliced-in step anchored after x1) and no post-insert GET
      // value is queued (an unconsumed once-value would leak into later tests).
      createPipelineStepMock.mockResolvedValueOnce({
        ...persistedCast,
        position: 0,
        parentStepId: "x1",
        reparentedStepIds: [],
      });
      renderDetailPage();
      await findStepRow(/Rename column/i);

      // Let the mount-triggered fingerprint settle before taking the baseline.
      await act(async () => {
        await new Promise((resolve) => setTimeout(resolve, 350));
      });
      const callsBeforeInsert = analyzePipelineMock.mock.calls.length;

      openStepSheet(/Rename column/i);
      chooseStepAction("Insert step after");
      fireEvent.click(await screen.findByRole("option", { name: /Cast type/i }));

      await waitFor(() =>
        expect(analyzePipelineMock.mock.calls.length).toBeGreaterThan(callsBeforeInsert),
      );
    });

    // HEL-407 (design.md Decision 9): StepCard folds `stepIndex` into its
    // preview fingerprint so a position-only change re-fetches an already-open
    // preview. An insert shifts every later step's `stepIndex` — verify that
    // machinery composes with insert (implement nothing new; assert only).
    // HEL-407 (design.md Decision 9): the preview fingerprint folds in `stepIndex`, so a position-only change
    // re-fetches an already-open preview. On the phone the open step's preview lives in the (modal) sheet, so an
    // insert cannot shift the open step; the same machinery is exercised by the open step's own move, which
    // changes its index while its sheet and preview stay open (implement nothing new; assert only).
    it("a step whose index changes while its sheet is open gets a new stepIndex, refreshing its open preview", async () => {
      fetchStepPreviewMock.mockResolvedValue({ rows: [], rowCount: 0 });
      reorderPipelineStepsMock.mockResolvedValue([
        { ...persistedFilter, position: 0 },
        { ...persistedRename, position: 1 },
      ]);
      renderDetailPage();
      await findStepRow(/Rename column/i);

      // Open Filter's sheet: its preview loads at once (the table has no "Preview data" toggle) — Filter is stepIndex 1.
      openStepSheet(/Filter rows/i);
      await waitFor(() => {
        expect(fetchStepPreviewMock).toHaveBeenCalledWith("pipe-1", "y1");
      });
      const callsBeforeMove = fetchStepPreviewMock.mock.calls.length;

      // Move Filter above Rename from its own sheet: its stepIndex goes 1 -> 0, changing its
      // `${stepIndex}:config` fingerprint, so the open preview refetches.
      chooseStepAction(/^Move step up/);

      await waitFor(
        () => expect(fetchStepPreviewMock.mock.calls.length).toBeGreaterThan(callsBeforeMove),
        { timeout: 2000 },
      );
      expect(fetchStepPreviewMock.mock.calls.at(-1)).toEqual(["pipe-1", "y1"]);
    });
  });

  it("pipeline name field is editable — Rename swaps the name for the input", async () => {
    const store = makeStore([], {
      currentPipeline: {
        id: "pipe-1",
        name: "My Pipeline",
        roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Source" }],
        lastRunStatus: null,
        lastRunAt: null,
        lastRunRowCount: null,
      },
      currentPipelineStatus: "succeeded",
    });
    renderDetailPage("pipe-1", store);

    expect(await screen.findByText("My Pipeline")).toBeInTheDocument();
    chooseHeaderAction("Rename");

    const input = screen.getByRole("textbox", { name: "Pipeline name" });
    expect(input).toBeInTheDocument();
    // The shared TextField primitive (HEL-440), not a raw input.
    expect(input).toHaveClass("ui-input");

    fireEvent.change(input, { target: { value: "New Output" } });
    expect(input).toHaveValue("New Output");
  });

  it("clicking Run pipeline dispatches submitPipelineRun", async () => {
    renderDetailPage("pipe-1");

    fireEvent.click(await screen.findByRole("button", { name: "Run pipeline" }));

    await waitFor(() => {
      expect(runPipelineMock).toHaveBeenCalledWith("pipe-1", undefined);
    });
  });

  // HEL-861 (task 5.4): the banner must render `runTruncationNotice` verbatim rather than being
  // present/absent by a test id. This is a PASS-THROUGH FIDELITY test, not coverage of the
  // notice's wording — the store is seeded with a fixture string here, so it stays green under
  // ANY backend wording change (evaluation-1 item 4). The composer's own wording is covered by
  // `PipelineRunServiceSpec.scala`'s `composeTruncationNotice` unit tests.

  it("renders the truncation warning banner with the notice content after a truncated run", () => {
    const notice =
      'Source "big-source" truncated: this run read the first 1000 rows returned, out of 3303 ' +
      "available, because of the 1000-row run cap. Results computed from this run — including " +
      "any filter, sort, or aggregate — describe only that partial population, not the full source.";
    const store = makeStore([], {
      runSourceTruncated: true,
      runSourceAvailableRowCount: 3303,
      runTruncationNotice: notice,
    });
    renderDetailPage("pipe-1", store);

    expect(screen.getByRole("alert")).toHaveTextContent("1000");
    expect(screen.getByRole("alert")).toHaveTextContent("3303");
    expect(screen.getByRole("alert")).toHaveTextContent("truncated");
  });
});
