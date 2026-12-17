import {
  clearRunState,
  createPipeline,
  fetchPipelines,
  pipelinesReducer,
  submitPipelineRun,
} from "./pipelinesSlice";
import * as pipelineService from "../services/pipelineService";
import type { PipelineSummary } from "../types/pipelineStep";
import type { RootState } from "../../../store/store";
import { newPipeline } from "../test/pipelinesSliceHelpers";

jest.mock("../services/pipelineService", () => ({
  getPipelines: jest.fn(),
  createPipeline: jest.fn(),
  runPipeline: jest.fn(),
  fetchRunHistory: jest.fn(),
  getPipelineById: jest.fn(),
  getPipelineSteps: jest.fn(),
  updatePipeline: jest.fn(),
  analyzePipeline: jest.fn(),
  getPipelineSchedule: jest.fn(),
  putPipelineSchedule: jest.fn(),
  deletePipelineSchedule: jest.fn(),
}));
jest.mock("../services/pipelineProposalService", () => ({
  applyPipelineProposal: jest.fn(),
}));

const getPipelinesMock = jest.mocked(pipelineService.getPipelines);

const testPipeline = {
  id: "p-1",
  name: "Sales Pipeline",
  roots: [{ id: "root-1", dataSourceId: "ds-sales", dataSourceName: "Sales API" }],
  lastRunStatus: "succeeded" as const,
  lastRunAt: "2026-05-01T10:00:00Z",
  lastRunRowCount: null as null,
};

describe("pipelinesSlice", () => {
  it("sets loading status when fetchPipelines is pending", () => {
    const nextState = pipelinesReducer(undefined, fetchPipelines.pending("req-1"));
    expect(nextState.status).toBe("loading");
    expect(nextState.error).toBeNull();
  });

  it("populates items when fetchPipelines fulfills", () => {
    const nextState = pipelinesReducer(
      undefined,
      fetchPipelines.fulfilled([testPipeline], "req-1"),
    );
    expect(nextState.status).toBe("succeeded");
    expect(nextState.items).toHaveLength(1);
    expect(nextState.items[0].name).toBe("Sales Pipeline");
    expect(nextState.error).toBeNull();
  });

  it("sets error status when fetchPipelines rejects", () => {
    const nextState = pipelinesReducer(
      undefined,
      fetchPipelines.rejected(null, "req-1", undefined, {
        message: "Failed to load pipelines.",
        kind: "error",
      }),
    );
    expect(nextState.status).toBe("failed");
    expect(nextState.error).toBe("Failed to load pipelines.");
    expect(nextState.errorKind).toBe("error");
  });

  it("clears previous error on pending", () => {
    const stateWithError = {
      items: [],
      status: "failed" as const,
      error: "Previous error",
      errorKind: "error" as const,
      createStatus: "idle" as const,
      paletteReadId: null,
      paletteReadFresh: false,
      paletteReadPending: false,
      createdDuringRead: [],
      deletedDuringRead: [],
      listReadSeq: 0,
      paletteReadSeq: 0,
      fetchReadSeq: 0,
      createError: null,
      runId: null,
      runStatus: null,
      runError: null,
      runIsDry: null,
      runHistory: {},
      runHistoryStatus: {},
      runHistoryRequestId: {},
      runHistoryOpenId: {},
      runHistoryLoadedOpenId: {},
      currentPipeline: null,
      currentPipelineStatus: "idle" as const,
      currentPipelineRequestedId: null,
      currentPipelineError: null,
      currentPipelineErrorKind: null,
      steps: {},
      stepsStatus: {},
      stepsError: {},
      updateStatus: "idle" as const,
      updateError: null,
      runResult: null,
      runRowCount: null,
      runStepRowCounts: {},
      runSourceRowCount: null,
      runPipelineId: null,
      runSourceTruncated: false,
      runSourceAvailableRowCount: null,
      runTruncationNotice: null,
      analyzeResult: {},
      analyzeStatus: {},
      analyzeError: {},
      createModalOpen: false,
      definitionChangedOutside: { pipelineId: null, seq: 0 },
      schedule: {},
      scheduleStatus: {},
      scheduleError: {},
      scheduleSaveStatus: "idle" as const,
      scheduleSaveError: null,
    };
    const nextState = pipelinesReducer(stateWithError, fetchPipelines.pending("req-2"));
    expect(nextState.error).toBeNull();
    expect(nextState.errorKind).toBeNull();
    expect(nextState.status).toBe("loading");
  });

  it("sets createStatus to loading when createPipeline is pending", () => {
    const nextState = pipelinesReducer(
      undefined,
      createPipeline.pending("req-1", {
        name: "x",
        roots: [{ sourceId: "s" }],
        outputDataTypeName: "o",
      }),
    );
    expect(nextState.createStatus).toBe("loading");
    expect(nextState.createError).toBeNull();
  });

  it("sets createStatus to succeeded when createPipeline fulfills", () => {
    const nextState = pipelinesReducer(
      undefined,
      createPipeline.fulfilled(newPipeline, "req-1", {
        name: "x",
        roots: [{ sourceId: "s" }],
        outputDataTypeName: "o",
      }),
    );
    expect(nextState.createStatus).toBe("succeeded");
    expect(nextState.createError).toBeNull();
  });

  it("sets createError when createPipeline rejects", () => {
    const nextState = pipelinesReducer(
      undefined,
      createPipeline.rejected(
        null,
        "req-1",
        { name: "x", roots: [{ sourceId: "s" }], outputDataTypeName: "o" },
        "Failed to create pipeline.",
      ),
    );
    expect(nextState.createStatus).toBe("failed");
    expect(nextState.createError).toBe("Failed to create pipeline.");
  });
});

describe("fetchPipelines thunk", () => {
  beforeEach(() => {
    getPipelinesMock.mockReset();
  });

  // F-104's dedupe `condition` reads `getState().pipelines.status`, so every
  // direct-thunk-invocation test here needs a `getState` that resolves a
  // real `pipelines` slice shape (not a bare `jest.fn()` with no
  // implementation, which returns `undefined` and makes the condition
  // callback throw on `undefined.pipelines` — silently aborting the thunk
  // before its payload creator ever runs).
  function idleGetState(): RootState {
    return { pipelines: { status: "idle" } } as unknown as RootState;
  }

  it("dispatches fulfilled with pipeline list on success", async () => {
    getPipelinesMock.mockResolvedValueOnce([testPipeline]);

    const dispatch = jest.fn();
    const getState = jest.fn(idleGetState);
    const thunk = fetchPipelines();

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "pipelines/fetchPipelines/fulfilled",
    );
    expect(fulfilledCall).toBeDefined();
    expect(fulfilledCall?.[0].payload).toEqual([testPipeline]);
  });

  it("normalizes an absent lastRunAt/lastRunStatus/lastRunRowCount (never-run pipeline) to null (F-042)", async () => {
    // spray-json omits an `Option[T] = None` field entirely rather than
    // serializing `null` — a never-run pipeline's wire payload has no
    // lastRunAt/lastRunStatus/lastRunRowCount keys at all.
    const neverRunWire = {
      id: "p-2",
      name: "Never Run Pipeline",
      roots: [{ id: "root-1", dataSourceId: "ds-1", dataSourceName: "Source" }],
    } as unknown as PipelineSummary;
    getPipelinesMock.mockResolvedValueOnce([neverRunWire]);

    const dispatch = jest.fn();
    const getState = jest.fn(idleGetState);
    const thunk = fetchPipelines();

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "pipelines/fetchPipelines/fulfilled",
    );
    expect(fulfilledCall?.[0].payload).toEqual([
      { ...neverRunWire, lastRunAt: null, lastRunStatus: null, lastRunRowCount: null },
    ]);
  });

  it("dispatches rejected on service error", async () => {
    getPipelinesMock.mockRejectedValueOnce(new Error("network error"));

    const dispatch = jest.fn();
    const getState = jest.fn(idleGetState);
    const thunk = fetchPipelines();

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    const rejectedCall = calls.find(
      ([action]) => action.type === "pipelines/fetchPipelines/rejected",
    );
    expect(rejectedCall).toBeDefined();
  });

  // F-104 — revisiting a page that calls `fetchPipelines()` (e.g.
  // `PipelinesPage`'s mount effect) must not re-issue the request while a
  // fetch is already in flight or has already succeeded.
  it("skips the request when a fetch is already in flight", async () => {
    const dispatch = jest.fn();
    const getState = jest.fn(() => ({ pipelines: { status: "loading" } }) as unknown as RootState);
    const thunk = fetchPipelines();

    await thunk(dispatch, getState, undefined);

    expect(getPipelinesMock).not.toHaveBeenCalled();
  });

  it("skips the request when the list has already loaded successfully", async () => {
    const dispatch = jest.fn();
    const getState = jest.fn(
      () => ({ pipelines: { status: "succeeded" } }) as unknown as RootState,
    );
    const thunk = fetchPipelines();

    await thunk(dispatch, getState, undefined);

    expect(getPipelinesMock).not.toHaveBeenCalled();
  });

  it("allows a retry when the previous fetch failed", async () => {
    getPipelinesMock.mockResolvedValueOnce([testPipeline]);
    const dispatch = jest.fn();
    const getState = jest.fn(() => ({ pipelines: { status: "failed" } }) as unknown as RootState);
    const thunk = fetchPipelines();

    await thunk(dispatch, getState, undefined);

    expect(getPipelinesMock).toHaveBeenCalledTimes(1);
  });
});

describe("submitPipelineRun reducer", () => {
  it("sets runStatus to queued when submitPipelineRun is pending", () => {
    const nextState = pipelinesReducer(
      undefined,
      submitPipelineRun.pending("req-1", { pipelineId: "p-1" }),
    );
    expect(nextState.runStatus).toBe("queued");
    expect(nextState.runId).toBeNull();
    expect(nextState.runError).toBeNull();
  });

  it("sets runResult and runStatus when submitPipelineRun fulfills", () => {
    const rows = [{ col_a: 1, col_b: "x" }];
    // HEL-1483: a fulfilment only lands on a run that owns the run state, so it follows its pending.
    const pending = pipelinesReducer(
      undefined,
      submitPipelineRun.pending("req-1", { pipelineId: "p-1" }),
    );
    const nextState = pipelinesReducer(
      pending,
      submitPipelineRun.fulfilled(
        { rowCount: 1, rows, stepRowCounts: {}, sourceRowCount: 0 },
        "req-1",
        { pipelineId: "p-1" },
      ),
    );
    expect(nextState.runId).toBeNull();
    expect(nextState.runStatus).toBe("succeeded");
    expect(nextState.runResult).toEqual(rows);
    expect(nextState.runRowCount).toBe(1);
  });

  it("clears runId and sets runError when submitPipelineRun rejects", () => {
    const pending = pipelinesReducer(
      undefined,
      submitPipelineRun.pending("req-1", { pipelineId: "p-1" }),
    );
    const nextState = pipelinesReducer(
      pending,
      submitPipelineRun.rejected(
        null,
        "req-1",
        { pipelineId: "p-1" },
        "Failed to start pipeline run.",
      ),
    );
    expect(nextState.runId).toBeNull();
    expect(nextState.runStatus).toBeNull();
    expect(nextState.runError).toBe("Failed to start pipeline run.");
  });
});

describe("clearRunState reducer (HEL-861 skeptic-final-1: stale banner-across-pipelines regression)", () => {
  it("clears the truncation fields alongside every other run-scoped field", () => {
    // Simulates the state left behind by a truncated run BEFORE navigating to a
    // different pipeline — PipelineDetailPage's id-keyed effect cleanup dispatches
    // clearRunState() on every pipeline switch (PipelineDetailPage.tsx:229-234).
    const stateWithTruncation = pipelinesReducer(
      pipelinesReducer(undefined, submitPipelineRun.pending("req-1", { pipelineId: "p-1" })),
      submitPipelineRun.fulfilled(
        {
          rowCount: 1000,
          rows: [],
          stepRowCounts: {},
          sourceRowCount: 1000,
          sourceTruncated: true,
          sourceAvailableRowCount: 3303,
          truncationNotice:
            'Source "big-source" truncated: this run read the first 1000 rows returned, out of ' +
            "3303 available, because of the 1000-row run cap.",
        },
        "req-1",
        { pipelineId: "p-1" },
      ),
    );
    // Precondition — the fixture actually carries truncation state before clearing.
    expect(stateWithTruncation.runSourceTruncated).toBe(true);
    expect(stateWithTruncation.runTruncationNotice).not.toBeNull();

    const nextState = pipelinesReducer(stateWithTruncation, clearRunState());

    expect(nextState.runSourceTruncated).toBe(false);
    expect(nextState.runSourceAvailableRowCount).toBeNull();
    expect(nextState.runTruncationNotice).toBeNull();
    // Every sibling run-scoped field is cleared too — same reducer, same call.
    expect(nextState.runId).toBeNull();
    expect(nextState.runStatus).toBeNull();
    expect(nextState.runResult).toBeNull();
  });
});
