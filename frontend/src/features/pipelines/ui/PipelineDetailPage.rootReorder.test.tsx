import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import {
  chooseStepAction,
  findStepRow,
  openStepSheet,
  stepRows,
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
  reorderPipelineSteps,
} from "../services/pipelineService";
import type { PipelineStep, PipelineSummary } from "../types/pipelineStep";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
  makeStore,
  renderDetailPage,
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

  // HEL-535 D5/5.12 pinned a rejected immediate DELETE (restore the step, one error toast, never a doubled "Failed to delete
  // step: Failed to delete step."). A delete is now a draft change with no request of its own; a server refusal arrives with
  // Save & run, and PipelineDetailPage.draftMode.test.tsx covers that notice.

  // HEL-407 (design.md Decision 7) — page-local `handleReorderSteps`: snapshot
  // → optimistic reorder → persisted-ids-only PUT → reconcile by id on
  // success → revert + toast on failure. Task 3.1.
  describe("reorder (HEL-407)", () => {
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

    beforeEach(() => {
      getPipelineStepsMock.mockResolvedValue([persistedRename, persistedFilter]);
    });

    // HEL-973 evaluation-1.md CR3 — the previous test deliberately never moves the lane
    // HEAD (its own comment says so), which is exactly the case that fails live: moving a
    // different step INTO the head slot must carry that root's `rootId` onto the new head
    // (CR1, `reorderLane`), or the orphaned root's whole chain (including its tail) gets
    // swept into another root's payload by `buildLaneGraph`'s totality sweep.
    it("on a two-root pipeline with a tail, moving a root's SECOND trunk step into the head slot still produces exactly both roots' trunk ids with no tail id", async () => {
      const twoRootPipeline: PipelineSummary = {
        ...defaultPipeline,
        roots: [
          { id: "root-1", dataSourceId: "src-1", dataSourceName: "Orders" },
          { id: "root-2", dataSourceId: "src-2", dataSourceName: "Shipments" },
        ],
      };
      getPipelineByIdMock.mockResolvedValue(twoRootPipeline);
      getPipelineStepsMock.mockResolvedValue([
        // root-1's trunk: a1 (head) -> b1. "Move step up" on b1 below moves it INTO the head
        // slot, displacing a1 -- the case CR3 adds coverage for.
        {
          id: "a1",
          pipelineId: "pipe-1",
          position: 0,
          rootId: "root-1",
          type: "rename",
          config: { renames: {} },
          createdAt: "",
          updatedAt: "",
        },
        {
          id: "b1",
          pipelineId: "pipe-1",
          position: 0,
          parentStepId: "a1",
          type: "filter",
          config: { combinator: "AND", conditions: [] },
          createdAt: "",
          updatedAt: "",
        },
        // A root-level TAIL off root-1 -- must never be sent, and must not silently absorb
        // root-1's whole (now-orphaned, pre-fix) chain via the totality sweep.
        {
          id: "tail1",
          pipelineId: "pipe-1",
          position: 1,
          rootId: "root-1",
          type: "cast",
          config: { casts: {} },
          createdAt: "",
          updatedAt: "",
        },
        {
          id: "x1",
          pipelineId: "pipe-1",
          position: 0,
          rootId: "root-2",
          type: "rename",
          config: { renames: {} },
          createdAt: "",
          updatedAt: "",
        },
      ]);
      reorderPipelineStepsMock.mockResolvedValue([]);

      const store = makeStore([], { currentPipeline: twoRootPipeline });
      renderDetailPage("pipe-1", store);
      await waitFor(() => expect(stepRows().length).toBeGreaterThan(0));

      openStepSheet(/Filter rows/i);
      chooseStepAction(/^Move step up/);

      expect(reorderPipelineStepsMock).toHaveBeenCalledTimes(1);
      const persistedIds = reorderPipelineStepsMock.mock.calls[0][1];
      expect(persistedIds).not.toContain("tail1");
      expect(new Set(persistedIds)).toEqual(new Set(["a1", "b1", "x1"]));
    });
  });

  // HEL-407 (design.md Decision 8) — reorder needs no new analyze-trigger
  // code: `stepsFingerprint` is order-sensitive, so the existing debounced
  // effect fires on its own. Task 3.3. Real timers (matching every other
  // test in this file) — the debounce is exercised by actually waiting it
  // out rather than faking timers around the page's async initial-load
  // thunks, which this file never does elsewhere.
  it("a reorder changes stepsFingerprint and the existing debounced analyze re-dispatches", async () => {
    getPipelineStepsMock.mockResolvedValue([
      {
        id: "x1",
        pipelineId: "pipe-1",
        position: 0,
        type: "rename",
        config: { renames: {} },
        createdAt: "",
        updatedAt: "",
      },
      {
        id: "y1",
        pipelineId: "pipe-1",
        position: 1,
        type: "filter",
        config: { combinator: "AND", conditions: [] },
        createdAt: "",
        updatedAt: "",
      },
    ]);
    reorderPipelineStepsMock.mockResolvedValue([]);

    renderDetailPage();
    await findStepRow(/Rename column/i);

    // Let the mount-triggered fingerprint settle before taking the baseline.
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 350));
    });
    const callsBeforeReorder = analyzePipelineMock.mock.calls.length;

    openStepSheet(/Filter rows/i);
    chooseStepAction(/^Move step up/);

    await waitFor(() =>
      expect(analyzePipelineMock.mock.calls.length).toBeGreaterThan(callsBeforeReorder),
    );
  });

  // HEL-972 (probe-findings.md D2/D3) — a step edit's debounced re-analyze
  // dispatch, if it fires while a run submitted via "Dry run"/"Run" is still
  // in flight, competes with that run for the same backend request-handling
  // resources: an isolated probe (disabling the debounced dispatch entirely)
  // dropped `e2e/hel912-lanes-rejoin.spec.ts`'s measured flake rate from
  // 4/20 to 0/20. Skipping the dispatch while a run is in flight removes
  // that contention at its source, without touching `OpDropdown` (whose
  // anchor-identity-churn mechanism the same probe's MutationObserver
  // instrumentation directly refuted — no menu-node removal was observed in
  // either captured failure).
  it("a reorder's debounced analyze is skipped while a run is in flight", async () => {
    getPipelineStepsMock.mockResolvedValue([
      {
        id: "x1",
        pipelineId: "pipe-1",
        position: 0,
        type: "rename",
        config: { renames: {} },
        createdAt: "",
        updatedAt: "",
      },
      {
        id: "y1",
        pipelineId: "pipe-1",
        position: 1,
        type: "filter",
        config: { combinator: "AND", conditions: [] },
        createdAt: "",
        updatedAt: "",
      },
    ]);
    reorderPipelineStepsMock.mockResolvedValue([]);
    fetchRunHistoryMock.mockResolvedValue([]);
    // Held open deliberately -- keeps `submitPipelineRun` unsettled (and so
    // `sseActive` true) for the reorder + debounce-window portion of this
    // test, mirroring how long a slow/contended backend keeps a real dry
    // run's own request in flight.
    let resolveRun: (value: {
      rowCount: number;
      rows: Record<string, unknown>[];
      stepRowCounts: Record<string, number>;
      sourceRowCount: number;
    }) => void = () => {};
    runPipelineMock.mockReturnValue(
      new Promise((resolve) => {
        resolveRun = resolve;
      }),
    );

    renderDetailPage();
    await findStepRow(/Rename column/i);

    // Let the mount-triggered fingerprint settle before taking the baseline.
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 350));
    });
    const callsBeforeRun = analyzePipelineMock.mock.calls.length;

    fireEvent.click(screen.getByRole("button", { name: "Dry run" }));
    await waitFor(() => expect(runPipelineMock).toHaveBeenCalledWith("pipe-1", true));

    openStepSheet(/Filter rows/i);
    chooseStepAction(/^Move step up/);

    // Well past the 300ms debounce window, with the run STILL in flight --
    // the reorder's own debounced analyze must not have fired.
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 500));
    });
    expect(analyzePipelineMock.mock.calls.length).toBe(callsBeforeRun);

    // Settle the held-open promise so the test doesn't leak a pending act()
    // across to the next test.
    await act(async () => {
      resolveRun({ rowCount: 0, rows: [], stepRowCounts: {}, sourceRowCount: 0 });
      await Promise.resolve();
    });
  });
});
