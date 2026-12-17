import { subscribeOutputRefresh } from "../../panels/state/outputFreshness";
import { refreshListsForEdits } from "./refreshListsForEdits";

// HEL-2043 (skeptic-final-2 CR1): the one place an apply (edits "all") and an Undo (the edits) refresh what the app holds also
// tells mounted panels to re-read their Output -- for the edit kinds that can change one, and for no other.
jest.mock("../../pipelines/state/pipelinesThunks", () => ({
  refreshPipelineList: () => ({ type: "t/refreshPipelineList" }),
  fetchPipelineById: () => ({ type: "t/byId" }),
  fetchPipelineSteps: () => ({ type: "t/steps" }),
}));
jest.mock("../../pipelines/state/outputsSlice", () => ({
  fetchOutputs: () => ({ type: "t/outs" }),
  refreshAllOutputs: () => ({ type: "t/allOuts" }),
}));
jest.mock("../../sources/state/sourcesSlice", () => ({ fetchSources: () => ({ type: "t/src" }) }));

const run = (edits: Parameters<typeof refreshListsForEdits>[0]) => {
  let n = 0;
  const off = subscribeOutputRefresh(() => {
    n += 1;
  });
  refreshListsForEdits(edits, jest.fn(), (() => ({
    pipelines: { currentPipeline: null },
    outputs: { allStatus: "idle" },
  })) as never);
  off();
  return n;
};

describe("refreshListsForEdits", () => {
  it("re-reads Outputs for an apply (all) and for Output, pipeline and step edits (an Undo)", () => {
    expect(run("all")).toBe(1);
    expect(run([{ target: { kind: "output" }, op: "update" }])).toBe(1);
    expect(run([{ target: { kind: "pipeline" }, op: "update" }])).toBe(1);
    expect(run([{ target: { kind: "pipelineStep" }, op: "delete" }])).toBe(1);
  });

  it("also for a data source edit (its name is part of a panel's provenance)", () => {
    expect(run([{ target: { kind: "dataSource" }, op: "update" }])).toBe(1);
  });

  it("does not for panel or dashboard edits", () => {
    expect(
      run([
        { target: { kind: "panel" }, op: "update" },
        { target: { kind: "dashboard" }, op: "delete" },
      ]),
    ).toBe(0);
  });
});
