/**
 * HEL-907 task 3.5 — call-routing tests for the Output tool handlers.
 * Mirrors `pipelineProposalHandlers.test.ts`'s fixture convention (a
 * minimal hand-rolled `HelioApi`-shaped mock). Every handler here is a thin
 * pass-through, so each test asserts (a) the right `HelioApi` method was
 * called with the right arguments and (b) its result is returned verbatim,
 * plus (c) a `HelioApiError` propagates as a rejected promise, never
 * swallowed.
 */

import { HelioApiError } from "../httpClient.js";
import type { DeleteOutputResponse, OutputResponse, OutputsResponse, Paged } from "../types.js";
import {
  addOutputHandler,
  deleteOutputHandler,
  getOutputHandler,
  getOutputRowsHandler,
  listOutputsHandler,
  updateOutputHandler,
} from "./outputsHandlers.js";
import { makeFakeApi, output } from "../testing/outputsHandlersFakes.js";

describe("addOutputHandler", () => {
  it("calls api.createOutput with a CreateOutputRequest built from the input and returns its result", async () => {
    let calledWith: [string, unknown] | undefined;
    const api = makeFakeApi({
      createOutput: async (pipelineId: string, req: unknown) => {
        calledWith = [pipelineId, req];
        return output;
      },
    });

    const result = await addOutputHandler(api, {
      pipelineId: "pipeline-1",
      nodeStepId: "step-1",
      kind: "table",
      name: "Weekly Revenue",
      config: { fieldMapping: { value: "amount" } },
    });

    expect(calledWith).toEqual([
      "pipeline-1",
      {
        nodeStepId: "step-1",
        kind: "table",
        name: "Weekly Revenue",
        config: { fieldMapping: { value: "amount" } },
      },
    ]);
    expect(result).toBe(output);
  });

  it("propagates a rejected api.createOutput call (e.g. an ACL rejection) as a rejected promise", async () => {
    const api = makeFakeApi({
      createOutput: async () => {
        throw new HelioApiError(403, "/api/pipelines/pipeline-1/outputs", "forbidden");
      },
    });

    await expect(
      addOutputHandler(api, { pipelineId: "pipeline-1", kind: "table", name: "X" }),
    ).rejects.toThrow(HelioApiError);
  });
});

describe("updateOutputHandler", () => {
  it("calls api.updateOutput with an UpdateOutputRequest and returns its result", async () => {
    let calledWith: [string, unknown] | undefined;
    const api = makeFakeApi({
      updateOutput: async (outputId: string, req: unknown) => {
        calledWith = [outputId, req];
        return output;
      },
    });

    const result = await updateOutputHandler(api, { outputId: "output-1", name: "Renamed" });

    expect(calledWith).toEqual(["output-1", { name: "Renamed", config: undefined }]);
    expect(result).toBe(output);
  });

  it("passes config.historyPayloads: true through to the PATCH body unchanged (HEL-1331)", async () => {
    let calledWith: [string, unknown] | undefined;
    const api = makeFakeApi({
      updateOutput: async (outputId: string, req: unknown) => {
        calledWith = [outputId, req];
        return output;
      },
    });

    await updateOutputHandler(api, { outputId: "output-1", config: { historyPayloads: true } });

    expect(calledWith).toEqual([
      "output-1",
      { name: undefined, config: { historyPayloads: true } },
    ]);
  });
});

describe("updateOutputHandler historyPayloadLimits passthrough (HEL-1372)", () => {
  it("returns the backend's historyPayloadLimits untouched", async () => {
    const limits = {
      maxRows: 500,
      maxBytes: 1048576,
      tiers: {
        free: { maxRuns: 0, maxAgeDays: 0 },
        beta: { maxRuns: 5, maxAgeDays: 3 },
        owner: { maxRuns: 30, maxAgeDays: 30 },
      },
    };
    const api = makeFakeApi({
      updateOutput: async () => ({ ...output, historyPayloadLimits: limits }),
    });
    const result = await updateOutputHandler(api, { outputId: "output-1", name: "x" });
    expect((result as { historyPayloadLimits?: unknown }).historyPayloadLimits).toEqual(limits);
  });
});

describe("deleteOutputHandler", () => {
  it("calls api.deleteOutput and returns its result", async () => {
    const response: DeleteOutputResponse = { removedPanelIds: ["panel-1", "panel-2"] };
    let calledWith: string | undefined;
    const api = makeFakeApi({
      deleteOutput: async (outputId: string) => {
        calledWith = outputId;
        return response;
      },
    });

    const result = await deleteOutputHandler(api, "output-1");

    expect(calledWith).toBe("output-1");
    expect(result).toBe(response);
  });
});

describe("listOutputsHandler", () => {
  it("calls api.listOutputsByPipeline when pipelineId is given", async () => {
    const response: OutputsResponse = { items: [output] };
    let calledWith: [string, string | undefined] | undefined;
    const api = makeFakeApi({
      listOutputsByPipeline: async (pipelineId: string, nodeStepId?: string) => {
        calledWith = [pipelineId, nodeStepId];
        return response;
      },
    });

    const result = await listOutputsHandler(api, {
      pipelineId: "pipeline-1",
      nodeStepId: "step-1",
    });

    expect(calledWith).toEqual(["pipeline-1", "step-1"]);
    expect(result).toBe(response);
  });

  it("calls api.listAllOutputs when pipelineId is omitted", async () => {
    const response: Paged<OutputResponse> = { items: [output], total: 1, offset: 0, limit: 200 };
    let calledWith: [number | undefined, number | undefined] | undefined;
    const api = makeFakeApi({
      listAllOutputs: async (limit?: number, offset?: number) => {
        calledWith = [limit, offset];
        return response;
      },
    });

    const result = await listOutputsHandler(api, { limit: 50, offset: 10 });

    expect(calledWith).toEqual([50, 10]);
    expect(result).toBe(response);
  });
});

describe("getOutputHandler", () => {
  it("calls api.getOutput and returns its result", async () => {
    const api = makeFakeApi({
      getOutput: async (id: string) => (id === "output-1" ? output : undefined),
    });
    const result = await getOutputHandler(api, "output-1");
    expect(result).toBe(output);
  });
});

describe("getOutputRowsHandler", () => {
  it("calls api.getOutputRows with pagination and returns its result", async () => {
    const response: Paged<Record<string, unknown>> = {
      items: [{ amount: 5 }],
      total: 1,
      offset: 0,
      limit: 200,
    };
    let calledWith: [string, number | undefined, number | undefined] | undefined;
    const api = makeFakeApi({
      getOutputRows: async (outputId: string, limit?: number, offset?: number) => {
        calledWith = [outputId, limit, offset];
        return response;
      },
    });

    const result = await getOutputRowsHandler(api, { outputId: "output-1", limit: 10, offset: 0 });

    expect(calledWith).toEqual(["output-1", 10, 0]);
    expect(result).toBe(response);
  });
});
