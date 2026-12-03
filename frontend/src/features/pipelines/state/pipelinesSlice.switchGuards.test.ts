import {
  clearRunState,
  draftSaveRunPending,
  draftSaveRunSettled,
  fetchPipelineById,
  pipelinesReducer,
  pipelineStepsReplaced,
  submitPipelineRun,
  updatePipeline,
} from "./pipelinesSlice";
import type { PipelineStep, PipelineSummary } from "../types/pipelineStep";
import { samplePipelineSummary } from "../test/pipelinesSliceHelpers";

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

describe("pipeline-switch guards (HEL-1483)", () => {
  const summary = (id: string): PipelineSummary => ({ ...samplePipelineSummary, id });
  const fetchFulfilled = (id: string) => fetchPipelineById.fulfilled(summary(id), "req", id);

  it("a run resolving after clearRunState (leaving its pipeline) does not write run state", () => {
    let state = pipelinesReducer(undefined, submitPipelineRun.pending("r", { pipelineId: "A" }));
    state = pipelinesReducer(state, clearRunState());
    const arg = { pipelineId: "A" };
    state = pipelinesReducer(
      state,
      submitPipelineRun.fulfilled(
        { rowCount: 1, rows: [{ x: 1 }], stepRowCounts: { a1: 1 }, sourceRowCount: 1 },
        "r",
        arg,
      ),
    );
    expect(state.runStatus).toBeNull();
    expect(state.runResult).toBeNull();
    expect(state.runStepRowCounts).toEqual({});
    state = pipelinesReducer(state, submitPipelineRun.rejected(null, "r", arg, "boom"));
    expect(state.runError).toBeNull();
  });

  it("a run for A is ignored while B owns the run state", () => {
    let state = pipelinesReducer(undefined, submitPipelineRun.pending("rb", { pipelineId: "B" }));
    state = pipelinesReducer(
      state,
      submitPipelineRun.fulfilled(
        { rowCount: 1, rows: [{ x: 1 }], stepRowCounts: {}, sourceRowCount: 1 },
        "ra",
        { pipelineId: "A" },
      ),
    );
    expect(state.runStatus).toBe("queued");
    expect(state.runResult).toBeNull();
  });

  it("clearRunState also resets the per-step and source row counts", () => {
    let state = pipelinesReducer(undefined, submitPipelineRun.pending("r", { pipelineId: "A" }));
    state = pipelinesReducer(
      state,
      submitPipelineRun.fulfilled(
        { rowCount: 1, rows: [], stepRowCounts: { a1: 4 }, sourceRowCount: 9 },
        "r",
        { pipelineId: "A" },
      ),
    );
    expect(state.runSourceRowCount).toBe(9);
    state = pipelinesReducer(state, clearRunState());
    expect(state.runStepRowCounts).toEqual({});
    expect(state.runSourceRowCount).toBeNull();
    expect(state.runPipelineId).toBeNull();
  });

  it("a fetchPipelineById response for a superseded pipeline is ignored and never strands status at loading", () => {
    let state = pipelinesReducer(undefined, fetchPipelineById.pending("ra", "A"));
    state = pipelinesReducer(state, fetchPipelineById.pending("rb", "B"));
    state = pipelinesReducer(state, fetchFulfilled("A"));
    expect(state.currentPipeline).toBeNull();
    expect(state.currentPipelineStatus).toBe("loading");
    state = pipelinesReducer(state, fetchFulfilled("B"));
    expect(state.currentPipeline?.id).toBe("B");
    expect(state.currentPipelineStatus).toBe("succeeded");
  });

  it("a late rejection for A does not fail or null out B", () => {
    let state = pipelinesReducer(undefined, fetchPipelineById.pending("ra", "A"));
    state = pipelinesReducer(state, fetchPipelineById.pending("rb", "B"));
    state = pipelinesReducer(state, fetchFulfilled("B"));
    state = pipelinesReducer(
      state,
      fetchPipelineById.rejected(null, "ra", "A", { message: "nope", kind: "not-found" }),
    );
    expect(state.currentPipeline?.id).toBe("B");
    expect(state.currentPipelineStatus).toBe("succeeded");
    expect(state.currentPipelineError).toBeNull();
  });

  it("requesting a different pipeline drops the previous pipeline's error; the same one keeps it", () => {
    let state = pipelinesReducer(undefined, fetchPipelineById.pending("ra", "A"));
    state = pipelinesReducer(
      state,
      fetchPipelineById.rejected(null, "ra", "A", { message: "nope", kind: "not-found" }),
    );
    expect(state.currentPipelineError).toBe("nope");
    const retry = pipelinesReducer(state, fetchPipelineById.pending("ra2", "A"));
    expect(retry.currentPipelineError).toBe("nope");
    const other = pipelinesReducer(state, fetchPipelineById.pending("rb", "B"));
    expect(other.currentPipelineError).toBeNull();
    expect(other.currentPipelineErrorKind).toBeNull();
  });

  it("a rename of A resolving while B is current does not replace currentPipeline", () => {
    let state = pipelinesReducer(undefined, fetchPipelineById.pending("rb", "B"));
    state = pipelinesReducer(state, fetchFulfilled("B"));
    state = pipelinesReducer(
      state,
      updatePipeline.fulfilled(summary("A"), "u", { id: "A", name: "x" }),
    );
    expect(state.currentPipeline?.id).toBe("B");
  });
});

// HEL-1631 (design.md D9): Save & run's run is synchronous inside the save request, so the run state is set before the POST and
// settled after it; both reducers carry the HEL-1483 `runPipelineId` ownership guard.
describe("draft save run state", () => {
  it("pending sets the same run fields submitPipelineRun.pending sets, as a real (non-dry) run owned by the pipeline", () => {
    const withError = {
      ...pipelinesReducer(undefined, { type: "@@init" }),
      runError: "old",
      runSourceTruncated: true,
    };
    const state = pipelinesReducer(withError, draftSaveRunPending({ pipelineId: "A" }));
    expect(state).toMatchObject({
      runStatus: "queued",
      runIsDry: false,
      runError: null,
      runPipelineId: "A",
      runSourceTruncated: false,
      runTruncationNotice: null,
    });
  });

  it("a settled run clears the in-session counts and rows so the spine falls back to the persisted ones", () => {
    let state = pipelinesReducer(undefined, draftSaveRunPending({ pipelineId: "A" }));
    state = { ...state, runStepRowCounts: { s1: 3 }, runResult: [{ a: 1 }], runRowCount: 1 };
    state = pipelinesReducer(state, draftSaveRunSettled({ pipelineId: "A", outcome: "succeeded" }));
    expect(state).toMatchObject({
      runStatus: "succeeded",
      runError: null,
      runResult: null,
      runRowCount: null,
      runStepRowCounts: {},
    });
  });

  it("a blocked run reads as failed with the assertion copy", () => {
    let state = pipelinesReducer(undefined, draftSaveRunPending({ pipelineId: "A" }));
    state = pipelinesReducer(state, draftSaveRunSettled({ pipelineId: "A", outcome: "blocked" }));
    expect(state).toMatchObject({ runStatus: "failed", runError: "Run blocked by an assertion" });
  });

  it("a refused run, and a failed save, put the run state back and leave runError null", () => {
    for (const outcome of ["refused", "failed"] as const) {
      let state = pipelinesReducer(undefined, draftSaveRunPending({ pipelineId: "A" }));
      state = pipelinesReducer(state, draftSaveRunSettled({ pipelineId: "A", outcome }));
      expect(state).toMatchObject({ runStatus: null, runIsDry: null, runError: null });
    }
  });

  it("a settle for a pipeline that no longer owns the run state is ignored", () => {
    let state = pipelinesReducer(undefined, draftSaveRunPending({ pipelineId: "A" }));
    state = pipelinesReducer(state, clearRunState());
    state = pipelinesReducer(state, draftSaveRunPending({ pipelineId: "B" }));
    const after = pipelinesReducer(
      state,
      draftSaveRunSettled({ pipelineId: "A", outcome: "succeeded" }),
    );
    expect(after).toEqual(state);
  });

  it("pipelineStepsReplaced stores the saved definition's steps for that pipeline only", () => {
    const steps = [{ id: "s1" }] as unknown as PipelineStep[];
    const state = pipelinesReducer(undefined, pipelineStepsReplaced({ pipelineId: "A", steps }));
    expect(state.steps.A).toBe(steps);
    expect(state.stepsStatus.A).toBe("succeeded");
    expect(state.steps.B).toBeUndefined();
  });
});
