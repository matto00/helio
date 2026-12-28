// HEL-2288 (design.md D5): the thunk gate, the one re-read after a refusal, and the sample store's handling of a refusal.

import { configureStore } from "@reduxjs/toolkit";

import { httpClient } from "../../../services/httpClient";
import { sourcesReducer } from "../../sources/state/sourcesSlice";
import { fetchSourceSample, sourceSamplesReducer } from "../../sources/state/sourceSamplesSlice";
import { selectBilledSourceIds } from "./billedSources";
import { outputsReducer, previewOutput, previewUnsavedOutputStep } from "./outputsSlice";
import { pipelineRootsReplaced, pipelinesReducer } from "./pipelinesSlice";

jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));
const http = jest.mocked(httpClient);

const refusal = {
  isAxiosError: true,
  response: { status: 409, data: { code: "SOURCE_READ_BILLED", message: "bills" } },
};

function setup(billedSourceIds: string[] | undefined) {
  const pipelines = pipelinesReducer(undefined, { type: "init" });
  const outputs = outputsReducer(undefined, { type: "init" });
  return configureStore({
    reducer: {
      pipelines: pipelinesReducer,
      outputs: outputsReducer,
      sources: sourcesReducer,
      sourceSamples: sourceSamplesReducer,
    },
    preloadedState: {
      pipelines: {
        ...pipelines,
        currentPipeline: {
          id: "p",
          name: "p",
          roots: [
            { id: "r1", dataSourceId: "bq", dataSourceName: "events" },
            { id: "r2", dataSourceId: "csv", dataSourceName: "regions" },
          ],
          lastRunStatus: null,
          lastRunAt: null,
          lastRunRowCount: null,
          billedSourceIds,
        },
        steps: {
          p: [
            { id: "b", type: "limit", rootId: "r1", config: { count: 1 } },
            { id: "f", type: "limit", rootId: "r2", config: { count: 1 } },
          ] as never,
        },
      },
      outputs: {
        ...outputs,
        byPipeline: {
          p: [
            { id: "on-b", nodeStepId: "b" },
            { id: "on-f", nodeStepId: "f" },
            { id: "on-r1", rootId: "r1" },
          ] as never,
        },
      },
    },
  });
}

/** The thunks are typed for the app store; this test store holds only the slices they touch. */
const run = (store: ReturnType<typeof setup>, thunk: unknown) =>
  store.dispatch(thunk as never) as unknown as Promise<unknown>;

beforeEach(() => {
  jest.clearAllMocks();
  http.post.mockResolvedValue({ data: { outputs: [] } });
  http.get.mockResolvedValue({ data: {} });
});

describe("the preview gate", () => {
  const sentFor = async (billed: string[] | undefined) => {
    const store = setup(billed);
    for (const outputId of ["on-b", "on-f", "on-r1"]) {
      await run(store, previewOutput({ pipelineId: "p", outputId }));
    }
    for (const stepId of ["b", "f", "__root__"]) {
      await run(store, previewUnsavedOutputStep({ pipelineId: "p", stepId }));
    }
    return [
      ...http.post.mock.calls.map(([url]) => url),
      ...http.get.mock.calls.map(([url]) => url),
    ];
  };

  it("sends only the previews of nodes that read no billed source", async () => {
    expect(await sentFor(["bq"])).toEqual([
      "/api/pipelines/p/preview",
      "/api/pipelines/p/steps/f/preview",
    ]);
    // The one Output preview sent names the Output on the free node.
    expect(JSON.stringify(http.post.mock.calls)).toContain("on-f");
    expect(JSON.stringify(http.post.mock.calls)).not.toContain("on-b");
  });

  it("sends every preview when no source is billed", async () => {
    expect(await sentFor(undefined)).toHaveLength(6);
  });

  it("uses the named node for an Output the store does not hold yet", async () => {
    const store = setup(["bq"]);
    await run(
      store,
      previewOutput({ pipelineId: "p", outputId: "new", node: { nodeStepId: "b" } }),
    );
    expect(http.post).not.toHaveBeenCalled();
  });
});

describe("a refusal the page did not expect", () => {
  it("reads the pipeline once, which brings the id, without replacing the pipeline", async () => {
    const store = setup(undefined);
    http.post.mockRejectedValue(refusal);
    let answer: (v: unknown) => void = () => {};
    http.get.mockReturnValue(new Promise((r) => (answer = r)) as never);

    await Promise.all(
      ["on-b", "on-r1"].map((outputId) => run(store, previewOutput({ pipelineId: "p", outputId }))),
    );
    expect(http.get.mock.calls).toEqual([["/api/pipelines/p"]]);
    answer({ data: { billedSourceIds: ["bq"] } });
    await new Promise((r) => setTimeout(r, 0));

    expect(store.getState().pipelines.currentPipeline?.billedSourceIds).toEqual(["bq"]);
    expect(store.getState().pipelines.currentPipeline?.name).toBe("p");
  });

  it("turns a refused automatic sample into waiting and never reads it unasked again", async () => {
    const store = setup(undefined);
    http.get.mockRejectedValueOnce(refusal);
    await store.dispatch(fetchSourceSample({ sourceId: "bq", pipelineId: "p" }));

    expect(store.getState().sourceSamples.entries.bq).toMatchObject({ status: "waiting" });
    expect(store.getState().sourceSamples.entries.bq.error).toBeUndefined();
    expect([...selectBilledSourceIds(store.getState() as never, "p")]).toEqual(["bq"]);
    await store.dispatch(fetchSourceSample({ sourceId: "bq", staleBefore: Date.now() + 1000 }));
    await store.dispatch(fetchSourceSample({ sourceId: "bq", force: true }));
    expect(http.get).toHaveBeenCalledTimes(1);
  });
});

describe("the billed ids", () => {
  it("survive a saved definition replacing the roots", () => {
    const store = setup(["bq"]);
    store.dispatch(pipelineRootsReplaced({ pipelineId: "p", roots: [] }));
    expect([...selectBilledSourceIds(store.getState() as never, "p")]).toEqual(["bq"]);
  });
});
