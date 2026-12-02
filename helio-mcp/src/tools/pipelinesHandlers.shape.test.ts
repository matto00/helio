/**
 * `addOutputsFromShapeHandler`.
 *
 * Split from `pipelinesHandlers.test.ts` (HEL-1945); the describe titles and test names are unchanged.
 */

import { HelioApiError } from "../httpClient.js";
import type { HelioApi } from "../helioApi.js";
import type { OutputResponse } from "../types.js";
import { addOutputsFromShapeHandler } from "./pipelinesHandlers.js";

describe("addOutputsFromShapeHandler", () => {
  const stepA = {
    id: "step-a",
    pipelineId: "pipeline-1",
    position: 0,
    type: "select",
    config: {},
    enabled: true,
    createdAt: "",
    updatedAt: "",
  };
  const stepB = {
    id: "step-b",
    pipelineId: "pipeline-1",
    position: 1,
    type: "sort",
    config: {},
    enabled: true,
    createdAt: "",
    updatedAt: "",
  };
  const output: OutputResponse = {
    id: "output-1",
    pipelineId: "pipeline-1",
    ownerId: "user-1",
    name: "Top customers",
    kind: "table",
    config: {},
    schema: [],
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
  };

  function makePipelinesApi(overrides: Partial<Record<keyof HelioApi, unknown>> = {}): HelioApi {
    const fake = {
      expandPipelineShape: async () => [{ kind: "select", config: {} }],
      addPipelineStep: async () => stepA,
      listPipelineSteps: async () => [],
      createOutput: async () => output,
      ...overrides,
    };
    return fake as unknown as HelioApi;
  }

  it("expands the shape, chains each step off the given stepId, then creates the Output on the LAST added step", async () => {
    const addPipelineStepCalls: unknown[] = [];
    let createOutputCalledWith: unknown;
    const api = makePipelinesApi({
      expandPipelineShape: async () => [
        { kind: "select", config: { fields: ["region"] } },
        { kind: "sort", config: { sortBy: [{ field: "revenue", direction: "desc" }] } },
      ],
      addPipelineStep: async (pipelineId: string, step: unknown) => {
        addPipelineStepCalls.push([pipelineId, step]);
        return addPipelineStepCalls.length === 1 ? stepA : stepB;
      },
      createOutput: async (pipelineId: string, req: unknown) => {
        createOutputCalledWith = [pipelineId, req];
        return output;
      },
    });

    const result = await addOutputsFromShapeHandler(api, {
      pipelineId: "pipeline-1",
      stepId: "anchor-step",
      shapeId: "top-n",
      params: { measure: "revenue", direction: "desc", n: 5 },
      outputName: "Top customers",
    });

    expect(addPipelineStepCalls).toEqual([
      [
        "pipeline-1",
        {
          type: "select",
          config: { fields: ["region"] },
          parentStepId: "anchor-step",
          rejectIfReparents: true,
        },
      ],
      [
        "pipeline-1",
        {
          type: "sort",
          config: { sortBy: [{ field: "revenue", direction: "desc" }] },
          parentStepId: "step-a",
        },
      ],
    ]);
    expect(createOutputCalledWith).toEqual([
      "pipeline-1",
      { nodeStepId: "step-b", kind: "table", name: "Top customers" },
    ]);
    expect(result).toEqual({ steps: [stepA, stepB], output });
  });

  it("branches off the pipeline's raw source (parentStepId undefined) when stepId is omitted", async () => {
    let firstStepCalledWith: unknown;
    const api = makePipelinesApi({
      addPipelineStep: async (pipelineId: string, step: unknown) => {
        firstStepCalledWith = step;
        return stepA;
      },
    });

    await addOutputsFromShapeHandler(api, {
      pipelineId: "pipeline-1",
      shapeId: "passthrough",
      params: { fields: ["region"] },
      outputName: "Region",
    });

    expect(firstStepCalledWith).toEqual({
      type: "select",
      config: {},
      parentStepId: undefined,
      rejectIfReparents: true,
    });
  });

  // HEL-1069: a stepId that already has children branches a SIBLING lane and re-parents nothing.
  it("sends attachAsTail:true (and no guard) for the first step when stepId already has children; later steps chain plainly", async () => {
    const calls: unknown[] = [];
    const api = makePipelinesApi({
      listPipelineSteps: async () => [
        { id: "anchor-step", type: "filter", position: 0, config: {} },
        {
          id: "existing-child",
          type: "aggregate",
          position: 0,
          config: {},
          parentStepId: "anchor-step",
        },
      ],
      expandPipelineShape: async () => [
        { kind: "select", config: {} },
        { kind: "sort", config: {} },
      ],
      addPipelineStep: async (_p: string, step: unknown) => {
        calls.push(step);
        return calls.length === 1 ? stepA : stepB;
      },
    });

    await addOutputsFromShapeHandler(api, {
      pipelineId: "pipeline-1",
      stepId: "anchor-step",
      shapeId: "top-n",
      params: {},
      outputName: "X",
    });

    expect(calls[0]).toMatchObject({ parentStepId: "anchor-step", attachAsTail: true });
    expect(calls[0]).not.toHaveProperty("rejectIfReparents");
    expect(calls[1]).toEqual({ type: "sort", config: {}, parentStepId: "step-a" });
  });

  it("does not read the step list when stepId is absent", async () => {
    const listPipelineSteps = jest.fn().mockResolvedValue([]);
    const api = makePipelinesApi({ listPipelineSteps });
    await addOutputsFromShapeHandler(api, {
      pipelineId: "pipeline-1",
      shapeId: "passthrough",
      params: {},
      outputName: "X",
    });
    expect(listPipelineSteps).not.toHaveBeenCalled();
  });

  it("defaults outputKind to 'table' when omitted", async () => {
    let createOutputCalledWith: unknown;
    const api = makePipelinesApi({
      createOutput: async (pipelineId: string, req: unknown) => {
        createOutputCalledWith = req;
        return output;
      },
    });

    await addOutputsFromShapeHandler(api, {
      pipelineId: "pipeline-1",
      shapeId: "passthrough",
      params: {},
      outputName: "X",
    });

    expect(createOutputCalledWith).toMatchObject({ kind: "table" });
  });

  it("passes outputKind through when given", async () => {
    let createOutputCalledWith: unknown;
    const api = makePipelinesApi({
      createOutput: async (pipelineId: string, req: unknown) => {
        createOutputCalledWith = req;
        return output;
      },
    });

    await addOutputsFromShapeHandler(api, {
      pipelineId: "pipeline-1",
      shapeId: "passthrough",
      params: {},
      outputName: "X",
      outputKind: "metric",
    });

    expect(createOutputCalledWith).toMatchObject({ kind: "metric" });
  });

  it("adds NOTHING when expand fails -- neither addPipelineStep nor createOutput is called", async () => {
    let addPipelineStepCalled = false;
    let createOutputCalled = false;
    const api = makePipelinesApi({
      expandPipelineShape: async () => {
        throw new HelioApiError(404, "/api/pipeline-shapes/bogus/expand", "Unknown shapeId: bogus");
      },
      addPipelineStep: async () => {
        addPipelineStepCalled = true;
        return stepA;
      },
      createOutput: async () => {
        createOutputCalled = true;
        return output;
      },
    });

    await expect(
      addOutputsFromShapeHandler(api, {
        pipelineId: "pipeline-1",
        shapeId: "bogus",
        params: {},
        outputName: "X",
      }),
    ).rejects.toThrow(HelioApiError);
    expect(addPipelineStepCalled).toBe(false);
    expect(createOutputCalled).toBe(false);
  });

  it("creates the Output anchored on stepId itself when expand returns zero steps", async () => {
    let createOutputCalledWith: unknown;
    const api = makePipelinesApi({
      expandPipelineShape: async () => [],
      createOutput: async (pipelineId: string, req: unknown) => {
        createOutputCalledWith = req;
        return output;
      },
    });

    await addOutputsFromShapeHandler(api, {
      pipelineId: "pipeline-1",
      stepId: "anchor-step",
      shapeId: "passthrough",
      params: {},
      outputName: "X",
    });

    expect(createOutputCalledWith).toMatchObject({ nodeStepId: "anchor-step" });
  });
});
