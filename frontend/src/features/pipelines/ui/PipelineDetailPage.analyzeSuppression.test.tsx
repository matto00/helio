import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { installPhoneShell } from "./pipelineDetailPageTestUtils";
import {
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
  getPipelineSchedule,
  getPipelineStepCatalog,
  reorderPipelineSteps,
} from "../services/pipelineService";
import type { PipelineAnalyzeResponse } from "../types/pipelineStep";
import {
  axiosError,
  stepCatalogFixture,
  emptyAnalyzeResponse,
  defaultPipeline,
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

  // HEL-972 CR2 -- the mirror of the test above: a suppressed dispatch must
  // RESUME once the guard clears, not be dropped permanently. Uses the
  // `analyzeStatus === "loading"` guard specifically (not `sseActive`,
  // which only clears via a real SSE `onTerminal` event that this jsdom
  // harness has no transport for) -- exactly the "two edits inside one
  // /analyze round trip" case CR2 called the sharper of the two drop paths.
  it("a suppressed analyze (blocked by an in-flight /analyze) is dispatched exactly once after the prior one settles", async () => {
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

    renderDetailPage();
    await findStepRow(/Rename column/i);

    // Let the mount effect's own (immediate, non-debounced) analyze call and
    // the seeded-steps debounce window settle before taking the baseline.
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 350));
    });
    const callsBeforeEdits = analyzePipelineMock.mock.calls.length;

    // Hold the FIRST edit's debounced analyze open -- this is what puts
    // `analyzeStatus` into "loading" for the second edit to collide with.
    let resolveFirstAnalyze: (value: PipelineAnalyzeResponse) => void = () => {};
    analyzePipelineMock.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          resolveFirstAnalyze = resolve;
        }),
    );

    openStepSheet(/Filter rows/i);

    // First edit: its debounce fires and dispatches -- now in flight/"loading".
    chooseStepAction(/^Move step up/);
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 350));
    });
    expect(analyzePipelineMock.mock.calls.length).toBe(callsBeforeEdits + 1);

    // Second edit while the first's analyze is still loading: its own
    // debounce must be DEFERRED, not dispatched -- no second concurrent call.
    chooseStepAction(/^Move step down/);
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 350));
    });
    expect(analyzePipelineMock.mock.calls.length).toBe(callsBeforeEdits + 1);

    // Resolve the first analyze -- `analyzeStatus` clears, which (via the
    // effect's `analyzeStatus` dependency, CR2) re-runs the debounce and
    // dispatches the deferred second edit's analyze exactly once.
    await act(async () => {
      resolveFirstAnalyze(emptyAnalyzeResponse);
      await Promise.resolve();
    });
    await waitFor(() => expect(analyzePipelineMock.mock.calls.length).toBe(callsBeforeEdits + 2));

    // And it stays at exactly that count -- no third, redundant dispatch.
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 350));
    });
    expect(analyzePipelineMock.mock.calls.length).toBe(callsBeforeEdits + 2);
  });

  // HEL-972 cycle 3 -- regression guard for a defect cycle 2's own test
  // suite could not see: `pendingAnalyzeRef` was set unconditionally
  // whenever the guard was active, including when the effect re-ran because
  // `analyzeStatus` flipped to "loading" as a side effect of the SAME
  // fingerprint's own dispatch (not a new edit). That spuriously re-arms the
  // pending flag, defeats the fingerprint bail-out, and causes an unbounded
  // redispatch loop once /analyze resolves SLOWER than the 300ms debounce
  // window -- which every other test in this file (fast/instant mocks) never
  // exercises. A test that only passes post-fix proves nothing here; this
  // one is written to fail against the cycle-2 code and pass after.
  it("a single edit's analyze settles once and does not redispatch indefinitely while idle", async () => {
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
    // Every analyze call resolves after 600ms -- slower than the 300ms
    // debounce window, the exact condition under which the cycle-2
    // regression loops (invisible under a fast/instant mock).
    analyzePipelineMock.mockImplementation(
      () => new Promise((resolve) => setTimeout(() => resolve(emptyAnalyzeResponse), 600)),
    );

    renderDetailPage();
    await findStepRow(/Rename column/i);

    // Let the mount effect's own (immediate) 600ms analyze settle first.
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 700));
    });
    const callsBeforeEdit = analyzePipelineMock.mock.calls.length;

    openStepSheet(/Filter rows/i);

    // ONE edit, then go completely idle -- no further edits at all.
    chooseStepAction(/^Move step up/);

    // Past the 300ms debounce, past the 600ms analyze, and then 5s of pure
    // idle -- the cycle-2 regression measured ~1 dispatch/830ms here,
    // indefinitely (6+ and still climbing at this point).
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 5500));
    });

    expect(analyzePipelineMock.mock.calls.length).toBe(callsBeforeEdit + 1);
  }, 15000);

  // HEL-972 final-gate CR1 -- `sseActive` is cleared ONLY by the SSE
  // `onTerminal` handler or a submit-failure catch. If the stream never
  // opens, drops mid-run, or its terminal event is simply missed (a live,
  // non-replaying subscribe racing a run that finishes first --
  // `PipelineRunStreamRoutes.scala`), `sseActive` stays true forever and the
  // deferral guard would suppress every future edit's analyze permanently.
  // This models exactly that: the run is submitted (so `sseActive` is set
  // true the ordinary way) but never settles and no SSE terminal event ever
  // arrives to clear it -- this test never touches the SSE layer at all,
  // which is the point. (A POST that settles terminal now closes the stream
  // itself, HEL-1643 D5, so the POST stays pending here.) Fake timers let `MAX_ANALYZE_DEFER_MS` (15s)
  // elapse without a real 15s wait.
  it("a step edit deferred by a run whose SSE stream never terminates eventually dispatches anyway", async () => {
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
    // HEL-1643: a run POST that SETTLES now closes the stream (redux terminal, design D5), which bounds the
    // deferral on its own. The bound this test locks is for a run that stays in flight with no terminal event, so
    // the POST itself never settles here.
    runPipelineMock.mockReturnValue(new Promise(() => undefined));

    jest.useFakeTimers();
    try {
      renderDetailPage();
      await act(async () => {
        await Promise.resolve();
        await Promise.resolve();
      });
      const callsBeforeEdit = analyzePipelineMock.mock.calls.length;

      // Submit a Dry run -- `submitPipelineRun` never settles (this is not a
      // submit FAILURE, which already clears `sseActive` via the existing
      // catch) and no SSE onTerminal event ever follows.
      fireEvent.click(screen.getByRole("button", { name: "Dry run" }));
      await act(async () => {
        await Promise.resolve();
        await Promise.resolve();
        await Promise.resolve();
      });

      openStepSheet(/Filter rows/i);
      chooseStepAction(/^Move step up/);

      // Past the 300ms debounce -- the edit is deferred (run "in flight"
      // forever, as far as this hook can tell), not dispatched yet.
      await act(async () => {
        jest.advanceTimersByTime(500);
      });
      expect(analyzePipelineMock.mock.calls.length).toBe(callsBeforeEdit);

      // Well short of the 15s bound -- still deferred, not dropped and not
      // yet force-dispatched.
      await act(async () => {
        jest.advanceTimersByTime(10000);
      });
      expect(analyzePipelineMock.mock.calls.length).toBe(callsBeforeEdit);

      // Past MAX_ANALYZE_DEFER_MS (15s total from the defer) -- the
      // watchdog fires and dispatches regardless of `sseActive` still being
      // true, rather than suppressing this edit's analyze forever.
      await act(async () => {
        jest.advanceTimersByTime(5000);
      });
      expect(analyzePipelineMock.mock.calls.length).toBe(callsBeforeEdit + 1);
    } finally {
      jest.useRealTimers();
    }
  });
});
