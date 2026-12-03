import { configureStore } from "@reduxjs/toolkit";
import {
  createPipeline,
  fetchPipelineById,
  fetchPipelineRunHistory,
  pipelinesReducer,
  submitPipelineRun,
} from "./pipelinesSlice";
import * as pipelineService from "../services/pipelineService";
import { newPipeline, samplePipelineSummary } from "../test/pipelinesSliceHelpers";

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
const createPipelineMock = jest.mocked(pipelineService.createPipeline);
const runPipelineMock = jest.mocked(pipelineService.runPipeline);
const fetchRunHistoryMock = jest.mocked(pipelineService.fetchRunHistory);

describe("submitPipelineRun thunk", () => {
  beforeEach(() => {
    runPipelineMock.mockReset();
  });

  it("dispatches fulfilled with rows on success", async () => {
    const rows = [{ col_a: 1, col_b: "x" }];
    runPipelineMock.mockResolvedValueOnce({
      rowCount: 1,
      rows,
      stepRowCounts: {},
      sourceRowCount: 0,
    });

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = submitPipelineRun({ pipelineId: "p-1" });

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "pipelines/submitPipelineRun/fulfilled",
    );
    expect(fulfilledCall).toBeDefined();
    expect(fulfilledCall?.[0].payload).toEqual({
      rowCount: 1,
      rows,
      stepRowCounts: {},
      sourceRowCount: 0,
    });
    expect(runPipelineMock).toHaveBeenCalledWith("p-1", undefined);
  });

  it("dispatches rejected on service error", async () => {
    runPipelineMock.mockRejectedValueOnce(new Error("network error"));

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = submitPipelineRun({ pipelineId: "p-1" });

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    const rejectedCall = calls.find(
      ([action]) => action.type === "pipelines/submitPipelineRun/rejected",
    );
    expect(rejectedCall).toBeDefined();
  });

  it("dispatches POST with ?dry=true when dryRun: true is passed", async () => {
    const rows = [{ col_a: 1 }];
    runPipelineMock.mockResolvedValueOnce({
      rowCount: 1,
      rows,
      stepRowCounts: {},
      sourceRowCount: 0,
    });

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = submitPipelineRun({ pipelineId: "p-1", dryRun: true });

    await thunk(dispatch, getState, undefined);

    expect(runPipelineMock).toHaveBeenCalledWith("p-1", true);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "pipelines/submitPipelineRun/fulfilled",
    );
    expect(fulfilledCall).toBeDefined();
    expect(fulfilledCall?.[0].payload).toEqual({
      rowCount: 1,
      rows,
      stepRowCounts: {},
      sourceRowCount: 0,
    });
  });
});

describe("fetchPipelineRunHistory", () => {
  const sampleRun = {
    id: "run-1",
    pipelineId: "p-1",
    status: "succeeded" as const,
    startedAt: "2026-05-01T10:00:00Z",
    completedAt: "2026-05-01T10:01:00Z",
    rowCount: 42,
    errorLog: null,
    triggerSource: "manual" as const,
    assertions: { passed: 0, warnFailed: 0, errorFailed: 0, failures: [] },
  };

  beforeEach(() => {
    fetchRunHistoryMock.mockReset();
  });

  // The thunk's `condition` reads the full `RootState`; this slice-only store is cast to the narrow
  // surface the tests use (`dispatch` of a thunk, `getState().pipelines`).
  function makeHistoryStore() {
    return configureStore({ reducer: { pipelines: pipelinesReducer } }) as unknown as {
      dispatch: (action: unknown) => Promise<unknown>;
      getState: () => { pipelines: ReturnType<typeof pipelinesReducer> };
    };
  }

  /** A promise the test resolves/rejects by hand, to control response ORDER. */
  function deferred<T>() {
    let resolve!: (value: T) => void;
    let reject!: (reason: unknown) => void;
    const promise = new Promise<T>((res, rej) => {
      resolve = res;
      reject = rej;
    });
    return { promise, resolve, reject };
  }

  it("stores run history keyed by pipelineId, with its open token, on fulfilled", async () => {
    fetchRunHistoryMock.mockResolvedValueOnce([sampleRun]);
    const store = makeHistoryStore();
    await store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 7 }));
    const state = store.getState().pipelines;
    expect(state.runHistory["p-1"]).toHaveLength(1);
    expect(state.runHistory["p-1"][0].rowCount).toBe(42);
    expect(state.runHistoryStatus["p-1"]).toBe("succeeded");
    expect(state.runHistoryLoadedOpenId["p-1"]).toBe(7);
  });

  it("replaces existing history for the same pipeline on re-fetch", async () => {
    fetchRunHistoryMock
      .mockResolvedValueOnce([sampleRun])
      .mockResolvedValueOnce([{ ...sampleRun, id: "run-2", rowCount: 99 }]);
    const store = makeHistoryStore();
    await store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    await store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    expect(fetchRunHistoryMock).toHaveBeenCalledTimes(2);
    expect(store.getState().pipelines.runHistory["p-1"]).toHaveLength(1);
    expect(store.getState().pipelines.runHistory["p-1"][0].id).toBe("run-2");
  });

  it("marks the pipeline failed, leaves runHistory untouched, on a service error", async () => {
    fetchRunHistoryMock.mockRejectedValueOnce(new Error("network error"));
    const store = makeHistoryStore();
    await store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    const state = store.getState().pipelines;
    expect(state.runHistory).toEqual({});
    expect(state.runHistoryStatus["p-1"]).toBe("failed");
    expect(state.runHistoryLoadedOpenId["p-1"]).toBeUndefined();
  });

  it("concurrent dispatches for one pipeline and one page open fetch once", async () => {
    const d = deferred<(typeof sampleRun)[]>();
    fetchRunHistoryMock.mockReturnValueOnce(d.promise);
    const store = makeHistoryStore();
    const first = store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    const second = store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    d.resolve([sampleRun]);
    await Promise.all([first, second]);
    expect(fetchRunHistoryMock).toHaveBeenCalledTimes(1);
  });

  it("does not dedupe across pipelines", async () => {
    const d = deferred<(typeof sampleRun)[]>();
    fetchRunHistoryMock.mockReturnValueOnce(d.promise).mockResolvedValueOnce([]);
    const store = makeHistoryStore();
    const a = store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    const b = store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-2", openId: 1 }));
    d.resolve([sampleRun]);
    await Promise.all([a, b]);
    expect(fetchRunHistoryMock).toHaveBeenCalledTimes(2);
    expect(fetchRunHistoryMock).toHaveBeenCalledWith("p-1");
    expect(fetchRunHistoryMock).toHaveBeenCalledWith("p-2");
  });

  it("does not dedupe across page opens of the same pipeline", async () => {
    const d = deferred<(typeof sampleRun)[]>();
    fetchRunHistoryMock.mockReturnValueOnce(d.promise).mockResolvedValueOnce([]);
    const store = makeHistoryStore();
    const a = store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    const b = store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 2 }));
    d.resolve([sampleRun]);
    await Promise.all([a, b]);
    expect(fetchRunHistoryMock).toHaveBeenCalledTimes(2);
  });

  it("fetches again after the previous request completed", async () => {
    fetchRunHistoryMock.mockResolvedValue([]);
    const store = makeHistoryStore();
    await store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    await store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    expect(fetchRunHistoryMock).toHaveBeenCalledTimes(2);
  });

  it("force bypasses the in-flight dedupe", async () => {
    const d = deferred<(typeof sampleRun)[]>();
    fetchRunHistoryMock.mockReturnValueOnce(d.promise).mockResolvedValueOnce([]);
    const store = makeHistoryStore();
    const a = store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    const b = store.dispatch(
      fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1, force: true }),
    );
    d.resolve([sampleRun]);
    await Promise.all([a, b]);
    expect(fetchRunHistoryMock).toHaveBeenCalledTimes(2);
  });

  it("an older response never overwrites a newer one", async () => {
    const older = deferred<(typeof sampleRun)[]>();
    const newer = deferred<(typeof sampleRun)[]>();
    fetchRunHistoryMock.mockReturnValueOnce(older.promise).mockReturnValueOnce(newer.promise);
    const store = makeHistoryStore();
    const a = store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    const b = store.dispatch(
      fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1, force: true }),
    );
    // The newer request lands first, then the older one arrives last.
    newer.resolve([{ ...sampleRun, id: "newer" }]);
    await b;
    older.resolve([{ ...sampleRun, id: "older" }]);
    await a;
    expect(store.getState().pipelines.runHistory["p-1"].map((r) => r.id)).toEqual(["newer"]);
    expect(store.getState().pipelines.runHistoryStatus["p-1"]).toBe("succeeded");
  });

  it("an older response that fails never marks a newer success failed", async () => {
    const older = deferred<(typeof sampleRun)[]>();
    fetchRunHistoryMock.mockReturnValueOnce(older.promise).mockResolvedValueOnce([sampleRun]);
    const store = makeHistoryStore();
    const a = store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    await store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1, force: true }));
    older.reject(new Error("late failure"));
    await a;
    expect(store.getState().pipelines.runHistoryStatus["p-1"]).toBe("succeeded");
  });

  it("a late response of an earlier page open records its own (older) open token", async () => {
    const d = deferred<(typeof sampleRun)[]>();
    fetchRunHistoryMock.mockReturnValueOnce(d.promise);
    const store = makeHistoryStore();
    const a = store.dispatch(fetchPipelineRunHistory({ pipelineId: "p-1", openId: 1 }));
    d.resolve([sampleRun]);
    await a;
    // Nothing was issued for open 2, so the loaded token is open 1's: not fresh for open 2.
    expect(store.getState().pipelines.runHistoryLoadedOpenId["p-1"]).toBe(1);
  });
});

describe("createPipeline thunk", () => {
  beforeEach(() => {
    createPipelineMock.mockReset();
  });

  it("dispatches fulfilled with the new pipeline summary on success", async () => {
    createPipelineMock.mockResolvedValueOnce(newPipeline);

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = createPipeline({
      name: "New Pipeline",
      roots: [{ sourceId: "src-1" }],
      outputDataTypeName: "RawData",
    });

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "pipelines/createPipeline/fulfilled",
    );
    expect(fulfilledCall).toBeDefined();
    expect(fulfilledCall?.[0].payload).toEqual(newPipeline);
  });

  it("dispatches rejected on service error", async () => {
    createPipelineMock.mockRejectedValueOnce(new Error("server error"));

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = createPipeline({
      name: "New Pipeline",
      roots: [{ sourceId: "src-1" }],
      outputDataTypeName: "RawData",
    });

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    const rejectedCall = calls.find(
      ([action]) => action.type === "pipelines/createPipeline/rejected",
    );
    expect(rejectedCall).toBeDefined();
  });
});

describe("fetchPipelineById reducer", () => {
  it("sets currentPipelineStatus to loading on pending", () => {
    const nextState = pipelinesReducer(undefined, fetchPipelineById.pending("req-1", "p-1"));
    expect(nextState.currentPipelineStatus).toBe("loading");
    expect(nextState.currentPipelineError).toBeNull();
  });

  it("sets currentPipeline on fulfilled", () => {
    const nextState = pipelinesReducer(
      undefined,
      fetchPipelineById.fulfilled(samplePipelineSummary, "req-1", "p-1"),
    );
    expect(nextState.currentPipelineStatus).toBe("succeeded");
    expect(nextState.currentPipeline).toEqual(samplePipelineSummary);
    expect(nextState.currentPipelineError).toBeNull();
  });

  it("sets currentPipelineStatus to failed on rejected", () => {
    const nextState = pipelinesReducer(
      undefined,
      fetchPipelineById.rejected(null, "req-1", "p-1", {
        message: "Failed to load pipeline.",
        kind: "error",
      }),
    );
    expect(nextState.currentPipelineStatus).toBe("failed");
    expect(nextState.currentPipelineError).toBe("Failed to load pipeline.");
    expect(nextState.currentPipelineErrorKind).toBe("error");
  });
});
