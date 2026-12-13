// HEL-2094 task 4.1 -- the palette's per-open pipeline list read (`refreshPipelineList`): it never disturbs the list's
// own status/error, and it only marks the list "fresh" for the palette when the CURRENT read lands.
import type { PipelineSummary } from "../types/pipelineStep";
import {
  createPipeline,
  deletePipeline,
  fetchPipelines,
  pipelinesReducer,
  refreshPipelineList,
} from "./pipelinesSlice";
import type { PipelinesState } from "./pipelinesSlice";

const summary = (id: string, name = id): PipelineSummary => ({
  id,
  name,
  roots: [],
  lastRunStatus: null,
  lastRunAt: null,
  lastRunRowCount: null,
});

function stateWith(partial: Partial<PipelinesState>): PipelinesState {
  return { ...pipelinesReducer(undefined, { type: "@@INIT" }), ...partial };
}

const createArg = { name: "n", roots: [] };

describe("refreshPipelineList reducers (HEL-2094 D2)", () => {
  it("never changes status, error or errorKind on pending, fulfilled or rejected", () => {
    const base = stateWith({ status: "succeeded", items: [summary("a")] });
    let state = pipelinesReducer(base, refreshPipelineList.pending("r1", undefined));
    expect(state.status).toBe("succeeded");
    state = pipelinesReducer(state, refreshPipelineList.fulfilled([summary("a")], "r1", undefined));
    expect(state.status).toBe("succeeded");
    expect(state.error).toBeNull();
    state = pipelinesReducer(state, refreshPipelineList.pending("r2", undefined));
    state = pipelinesReducer(
      state,
      refreshPipelineList.rejected(null, "r2", undefined, { message: "x", kind: "error" }),
    );
    expect(state.status).toBe("succeeded");
    expect(state.error).toBeNull();
    expect(state.errorKind).toBeNull();
  });

  it("pending clears freshness; fulfilled replaces items and marks the list fresh", () => {
    let state = stateWith({ status: "succeeded", items: [summary("a")] });
    state = pipelinesReducer(state, refreshPipelineList.pending("r1", undefined));
    state = pipelinesReducer(state, refreshPipelineList.fulfilled([summary("b")], "r1", undefined));
    expect(state.items.map((p) => p.id)).toEqual(["b"]);
    expect(state.paletteReadFresh).toBe(true);
    expect(state.paletteReadPending).toBe(false);
    state = pipelinesReducer(state, refreshPipelineList.pending("r2", undefined));
    expect(state.paletteReadFresh).toBe(false);
    expect(state.paletteReadPending).toBe(true);
  });

  it("keeps a pipeline created while the read was pending, though the payload lacks it", () => {
    let state = stateWith({ status: "succeeded", items: [summary("a")] });
    state = pipelinesReducer(state, refreshPipelineList.pending("r1", undefined));
    state = pipelinesReducer(state, createPipeline.fulfilled(summary("new"), "c1", createArg));
    state = pipelinesReducer(state, refreshPipelineList.fulfilled([summary("a")], "r1", undefined));
    expect(state.items.map((p) => p.id).sort()).toEqual(["a", "new"]);
    expect(state.paletteReadFresh).toBe(true);
  });

  it("drops a pipeline deleted while the read was pending, though the payload lists it", () => {
    let state = stateWith({ status: "succeeded", items: [summary("a"), summary("gone")] });
    state = pipelinesReducer(state, refreshPipelineList.pending("r1", undefined));
    state = pipelinesReducer(state, deletePipeline.fulfilled("gone", "d1", "gone"));
    state = pipelinesReducer(
      state,
      refreshPipelineList.fulfilled([summary("a"), summary("gone")], "r1", undefined),
    );
    expect(state.items.map((p) => p.id)).toEqual(["a"]);
  });

  it("a superseded read changes nothing, and only the current read marks the list fresh", () => {
    let state = stateWith({ status: "succeeded", items: [summary("a")] });
    state = pipelinesReducer(state, refreshPipelineList.pending("r1", undefined));
    state = pipelinesReducer(state, refreshPipelineList.pending("r2", undefined));
    state = pipelinesReducer(
      state,
      refreshPipelineList.fulfilled([summary("old")], "r1", undefined),
    );
    expect(state.items.map((p) => p.id)).toEqual(["a"]);
    expect(state.paletteReadFresh).toBe(false);
    expect(state.paletteReadPending).toBe(true);
    state = pipelinesReducer(
      state,
      refreshPipelineList.rejected(null, "r1", undefined, { message: "x", kind: "error" }),
    );
    expect(state.paletteReadPending).toBe(true);
    state = pipelinesReducer(state, refreshPipelineList.fulfilled([summary("b")], "r2", undefined));
    expect(state.items.map((p) => p.id)).toEqual(["b"]);
    expect(state.paletteReadFresh).toBe(true);
  });

  it("a rejected current read leaves the list not fresh and the items unchanged", () => {
    let state = stateWith({ status: "succeeded", items: [summary("a")] });
    state = pipelinesReducer(state, refreshPipelineList.pending("r1", undefined));
    state = pipelinesReducer(
      state,
      refreshPipelineList.rejected(null, "r1", undefined, { message: "x", kind: "error" }),
    );
    expect(state.paletteReadFresh).toBe(false);
    expect(state.paletteReadPending).toBe(false);
    expect(state.items.map((p) => p.id)).toEqual(["a"]);
  });

  it("a fetchPipelines issued BEFORE the read, landing after it, clears freshness", () => {
    let state = stateWith({ status: "idle" });
    state = pipelinesReducer(state, fetchPipelines.pending("f1", undefined));
    state = pipelinesReducer(state, refreshPipelineList.pending("r1", undefined));
    state = pipelinesReducer(state, refreshPipelineList.fulfilled([summary("a")], "r1", undefined));
    expect(state.paletteReadFresh).toBe(true);
    state = pipelinesReducer(state, fetchPipelines.fulfilled([summary("a")], "f1", undefined));
    expect(state.paletteReadFresh).toBe(false);
  });

  it("a fetchPipelines issued AFTER the read does not clear freshness", () => {
    let state = stateWith({ status: "idle" });
    state = pipelinesReducer(state, refreshPipelineList.pending("r1", undefined));
    state = pipelinesReducer(state, fetchPipelines.pending("f1", undefined));
    state = pipelinesReducer(state, refreshPipelineList.fulfilled([summary("a")], "r1", undefined));
    state = pipelinesReducer(state, fetchPipelines.fulfilled([summary("a")], "f1", undefined));
    expect(state.paletteReadFresh).toBe(true);
  });
});
