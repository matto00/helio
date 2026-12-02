/**
 * `addPipelineRootHandler` and `removePipelineRootHandler`.
 *
 * Split from `pipelinesHandlers.test.ts` (HEL-1945); the describe titles and test names are unchanged.
 */

import type { PipelineRootSummaryResponse, RemovePipelineRootResponse } from "../types.js";
import { addPipelineRootHandler, removePipelineRootHandler } from "./pipelinesHandlers.js";
import { makeFakeApi } from "../testing/pipelinesHandlersFakes.js";

describe("addPipelineRootHandler", () => {
  it("calls api.addPipelineRoot with {sourceId} set from source.sourceId when an existing source is referenced", async () => {
    let calledWith: [string, unknown] | undefined;
    const newRoot: PipelineRootSummaryResponse = {
      id: "root-2",
      dataSourceId: "source-2",
      dataSourceName: "Source 2",
    };
    const api = makeFakeApi({
      addPipelineRoot: async (pipelineId: string, req: unknown) => {
        calledWith = [pipelineId, req];
        return newRoot;
      },
    });

    const result = await addPipelineRootHandler(api, {
      pipelineId: "pipeline-1",
      source: { sourceId: "source-2" },
    });

    expect(calledWith).toEqual(["pipeline-1", { sourceId: "source-2" }]);
    expect(result).toEqual(newRoot);
  });

  it("creates a static inline source first, then the root, using the freshly-created source's id", async () => {
    let createDataSourceCalledWith: unknown;
    let addRootCalledWith: unknown;
    const api = makeFakeApi({
      createDataSource: async (req: unknown) => {
        createDataSourceCalledWith = req;
        return { id: "new-source-1", name: "Inline Static", type: "static", tag: null };
      },
      addPipelineRoot: async (_pipelineId: string, req: unknown) => {
        addRootCalledWith = req;
        return { id: "root-2", dataSourceId: "new-source-1", dataSourceName: "Inline Static" };
      },
    });

    await addPipelineRootHandler(api, {
      pipelineId: "pipeline-1",
      source: {
        type: "static",
        name: "Inline Static",
        config: { columns: [{ name: "amount", type: "float" }], rows: [[1]] },
      },
    });

    expect(createDataSourceCalledWith).toEqual({
      name: "Inline Static",
      columns: [{ name: "amount", type: "float" }],
      rows: [[1]],
    });
    expect(addRootCalledWith).toEqual({ sourceId: "new-source-1" });
  });

  it("reports the orphaned inline source id in the thrown error when the add-root call fails", async () => {
    const api = makeFakeApi({
      createDataSource: async () => ({
        id: "new-source-1",
        name: "Inline Static",
        type: "static",
        tag: null,
      }),
      addPipelineRoot: async () => {
        throw new Error("backend 400");
      },
    });

    await expect(
      addPipelineRootHandler(api, {
        pipelineId: "pipeline-1",
        source: { type: "static", name: "Inline Static", config: { columns: [], rows: [] } },
      }),
    ).rejects.toThrow(/orphaned DataSource id: new-source-1/);
  });
});

describe("removePipelineRootHandler", () => {
  it("calls api.removePipelineRoot with the given pipelineId/rootId and returns its result", async () => {
    let calledWith: [string, string] | undefined;
    const response: RemovePipelineRootResponse = { removedStepCount: 3, removedOutputCount: 1 };
    const api = makeFakeApi({
      removePipelineRoot: async (pipelineId: string, rootId: string) => {
        calledWith = [pipelineId, rootId];
        return response;
      },
    });

    const result = await removePipelineRootHandler(api, {
      pipelineId: "pipeline-1",
      rootId: "root-2",
    });

    expect(calledWith).toEqual(["pipeline-1", "root-2"]);
    expect(result).toEqual(response);
  });
});
