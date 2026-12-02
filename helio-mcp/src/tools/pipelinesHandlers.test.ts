/**
 * HEL-907 task 3.2 — call-routing tests for `createPipelineHandler`.
 * Mirrors `pipelineProposalHandlers.test.ts`'s fixture convention.
 */

import { HelioApiError } from "../httpClient.js";
import type { OutputResponse, OutputsResponse } from "../types.js";
import { createPipelineHandler } from "./pipelinesHandlers.js";
import { summary, makeFakeApi } from "../testing/pipelinesHandlersFakes.js";

describe("createPipelineHandler", () => {
  it("calls api.createPipeline with roots: [{sourceId}] set from source.sourceId when an existing source is referenced", async () => {
    let calledWith: unknown;
    const api = makeFakeApi({
      createPipeline: async (req: unknown) => {
        calledWith = req;
        return summary;
      },
    });

    const result = await createPipelineHandler(api, {
      name: "Revenue pipeline",
      roots: [{ sourceId: "source-1" }],
      steps: [],
      outputs: [],
    });

    expect(calledWith).toEqual({
      name: "Revenue pipeline",
      roots: [{ sourceId: "source-1" }],
      tag: undefined,
      steps: [],
      outputs: [],
    });
    expect(result).toEqual(summary);
  });

  // HEL-913 task 9.1/9.2 -- the widening this ticket's own R6/HEL-914 acceptance criterion
  // depends on: one create_pipeline call resolves MULTIPLE roots, in order, and sends them all
  // as one roots[] array (never a single scalar, never a truncated array).
  it("resolves MULTIPLE roots, in order, sending all of them as one roots[] array", async () => {
    let calledWith: unknown;
    let createDataSourceCalledWith: unknown;
    const api = makeFakeApi({
      createDataSource: async (req: unknown) => {
        createDataSourceCalledWith = req;
        return { id: "new-source-2", name: "Inline Static Root", type: "static", tag: null };
      },
      createPipeline: async (req: unknown) => {
        calledWith = req;
        return summary;
      },
    });

    await createPipelineHandler(api, {
      name: "Two-Root Pipeline",
      roots: [
        { sourceId: "source-1", clientId: "rootA" },
        {
          type: "static",
          name: "Inline Static Root",
          clientId: "rootB",
          config: { columns: [{ name: "v", type: "string" }], rows: [["x"]] },
        },
      ],
      steps: [],
      outputs: [],
    });

    expect(createDataSourceCalledWith).toEqual({
      name: "Inline Static Root",
      columns: [{ name: "v", type: "string" }],
      rows: [["x"]],
    });
    expect(calledWith).toEqual({
      name: "Two-Root Pipeline",
      roots: [
        { sourceId: "source-1", clientId: "rootA" },
        { sourceId: "new-source-2", clientId: "rootB" },
      ],
      tag: undefined,
      steps: [],
      outputs: [],
    });
  });

  it("reports EVERY earlier root's orphaned inline source when a LATER root's resolution fails", async () => {
    let createDataSourceCallCount = 0;
    const api = makeFakeApi({
      createDataSource: async () => {
        createDataSourceCallCount += 1;
        return {
          id: `new-source-${createDataSourceCallCount}`,
          name: "x",
          type: "static",
          tag: null,
        };
      },
    });

    await expect(
      createPipelineHandler(api, {
        name: "X",
        roots: [
          { type: "static", config: { columns: [], rows: [] } },
          { type: "static", config: { columns: [], rows: [] } },
          // third root: neither sourceId nor a recognized type -- fails resolution
          {},
        ],
        steps: [],
        outputs: [],
      }),
    ).rejects.toThrow(/orphaned DataSource ids: new-source-1, new-source-2/);
  });

  it("creates a static inline source first, then the pipeline, using the freshly-created source's id", async () => {
    let createDataSourceCalledWith: unknown;
    let createPipelineCalledWith: unknown;
    const api = makeFakeApi({
      createDataSource: async (req: unknown) => {
        createDataSourceCalledWith = req;
        return {
          id: "new-source-1",
          name: "Inline Static",
          type: "static",
          createdAt: "",
          updatedAt: "",
        };
      },
      createPipeline: async (req: unknown) => {
        createPipelineCalledWith = req;
        return summary;
      },
    });

    await createPipelineHandler(api, {
      name: "Revenue pipeline",
      roots: [
        {
          type: "static",
          name: "Inline Static",
          config: { columns: [{ name: "amount", type: "float" }], rows: [[1]] },
        },
      ],
      steps: [],
      outputs: [],
    });

    expect(createDataSourceCalledWith).toEqual({
      name: "Inline Static",
      columns: [{ name: "amount", type: "float" }],
      rows: [[1]],
    });
    expect(createPipelineCalledWith).toMatchObject({ roots: [{ sourceId: "new-source-1" }] });
  });

  it("reports the orphaned inline source id in the thrown error when the pipeline-create call fails", async () => {
    const api = makeFakeApi({
      createDataSource: async () => ({
        id: "orphan-source-1",
        name: "X",
        type: "static",
        createdAt: "",
        updatedAt: "",
      }),
      createPipeline: async () => {
        throw new HelioApiError(400, "/api/pipelines", "boom");
      },
    });

    await expect(
      createPipelineHandler(api, {
        name: "X",
        roots: [{ type: "static", config: { columns: [], rows: [] } }],
        steps: [],
        outputs: [],
      }),
    ).rejects.toThrow(/orphan-source-1/);
  });

  it("does NOT mention an orphaned source when the source was an existing sourceId (nothing was created)", async () => {
    const api = makeFakeApi({
      createPipeline: async () => {
        throw new HelioApiError(404, "/api/pipelines", "Data source not found");
      },
    });

    await expect(
      createPipelineHandler(api, {
        name: "X",
        roots: [{ sourceId: "source-1" }],
        steps: [],
        outputs: [],
      }),
    ).rejects.toThrow(HelioApiError);
  });

  it("rejects an inline source whose type is csv, naming create_csv_data_source as the workaround", async () => {
    const api = makeFakeApi();

    await expect(
      createPipelineHandler(api, {
        name: "X",
        // @ts-expect-error -- csv is deliberately not in the accepted inline-type union
        roots: [{ type: "csv", config: {} }],
        steps: [],
        outputs: [],
      }),
    ).rejects.toThrow(/create_csv_data_source/);
  });

  it("follows up with listOutputsByPipeline and attaches its result when outputs were requested", async () => {
    const output: OutputResponse = {
      id: "output-1",
      pipelineId: "pipeline-1",
      ownerId: "user-1",
      name: "Weekly Revenue",
      kind: "table",
      config: {},
      schema: [],
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
    };
    const api = makeFakeApi({
      listOutputsByPipeline: async (pipelineId: string): Promise<OutputsResponse> =>
        pipelineId === "pipeline-1" ? { items: [output] } : { items: [] },
    });

    const result = await createPipelineHandler(api, {
      name: "Revenue pipeline",
      roots: [{ sourceId: "source-1" }],
      steps: [],
      outputs: [{ kind: "table", name: "Weekly Revenue" }],
    });

    expect(result.outputs).toEqual([output]);
  });

  it("does NOT call listOutputsByPipeline when no outputs were requested", async () => {
    let called = false;
    const api = makeFakeApi({
      listOutputsByPipeline: async (): Promise<OutputsResponse> => {
        called = true;
        return { items: [] };
      },
    });

    const result = await createPipelineHandler(api, {
      name: "Revenue pipeline",
      roots: [{ sourceId: "source-1" }],
      steps: [],
      outputs: [],
    });

    expect(called).toBe(false);
    expect(result.outputs).toBeUndefined();
  });
});
