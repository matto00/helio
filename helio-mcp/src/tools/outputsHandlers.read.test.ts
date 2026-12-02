/**
 * The Output read handlers: panels, assertion status, provenance, previews, capabilities and history.
 *
 * Split from `outputsHandlers.test.ts` (HEL-1945); the describe titles and test names are unchanged.
 */

import { HelioApiError } from "../httpClient.js";
import type {
  AssertionStatusResponse,
  NodeCapabilitiesResponse,
  OutputPanelPlacementResponse,
  OutputHistoryResponse,
  OutputProvenanceResponse,
  PipelinePreviewResponse,
} from "../types.js";
import {
  getOutputAssertionStatusHandler,
  getOutputCapabilitiesHandler,
  getOutputHistoryHandler,
  getOutputPanelsHandler,
  getOutputProvenanceHandler,
  previewOutputsHandler,
} from "./outputsHandlers.js";
import { makeFakeApi } from "../testing/outputsHandlersFakes.js";

describe("getOutputPanelsHandler", () => {
  it("calls api.listOutputPanels and returns its result", async () => {
    const response: OutputPanelPlacementResponse[] = [
      { panelId: "panel-1", dashboardId: "dash-1" },
    ];
    const api = makeFakeApi({ listOutputPanels: async () => response });
    const result = await getOutputPanelsHandler(api, "output-1");
    expect(result).toBe(response);
  });
});

describe("getOutputAssertionStatusHandler", () => {
  it("calls api.getOutputAssertionStatus and returns its result", async () => {
    const response: AssertionStatusResponse = {
      outputId: "output-1",
      invalid: false,
      failedRuleCount: 0,
    };
    const api = makeFakeApi({ getOutputAssertionStatus: async () => response });
    const result = await getOutputAssertionStatusHandler(api, "output-1");
    expect(result).toBe(response);
  });
});

describe("getOutputProvenanceHandler", () => {
  it("calls api.getOutputProvenance with the output id and returns its result verbatim", async () => {
    const response: OutputProvenanceResponse = {
      outputId: "output-1",
      pipeline: { id: "p-1", name: "Pipe" },
      sources: [{ id: "s-1", name: "Sales", kind: "dataset" }],
      nodePath: ["filter"],
      lastRun: null,
      assertions: { defined: false, passed: 0, failed: 0, warned: 0, rootBound: false },
    };
    let calledWith: string | undefined;
    const api = makeFakeApi({
      getOutputProvenance: async (id: string) => {
        calledWith = id;
        return response;
      },
    });
    expect(await getOutputProvenanceHandler(api, "output-1")).toBe(response);
    expect(calledWith).toBe("output-1");
  });

  it("propagates a HelioApiError (e.g. the 404 for an unreadable Output)", async () => {
    const api = makeFakeApi({
      getOutputProvenance: async () => {
        throw new HelioApiError(404, "/api/outputs/nope/provenance", "Output not found");
      },
    });
    await expect(getOutputProvenanceHandler(api, "nope")).rejects.toBeInstanceOf(HelioApiError);
  });
});

describe("previewOutputsHandler", () => {
  it("calls api.previewOutputs with pipelineId/outputId and returns its result", async () => {
    const response: PipelinePreviewResponse = {
      outputs: [{ outputId: "output-1", preview: { rows: [], rowCount: 0 } }],
    };
    let calledWith: [string, string | undefined] | undefined;
    const api = makeFakeApi({
      previewOutputs: async (pipelineId: string, outputId?: string) => {
        calledWith = [pipelineId, outputId];
        return response;
      },
    });

    const result = await previewOutputsHandler(api, {
      pipelineId: "pipeline-1",
      outputId: "output-1",
    });

    expect(calledWith).toEqual(["pipeline-1", "output-1"]);
    expect(result).toBe(response);
  });

  it("passes outputId through as undefined when omitted (all-Outputs arm)", async () => {
    const response: PipelinePreviewResponse = { outputs: [] };
    let calledWith: [string, string | undefined] | undefined;
    const api = makeFakeApi({
      previewOutputs: async (pipelineId: string, outputId?: string) => {
        calledWith = [pipelineId, outputId];
        return response;
      },
    });

    await previewOutputsHandler(api, { pipelineId: "pipeline-1" });

    expect(calledWith).toEqual(["pipeline-1", undefined]);
  });
});

describe("getOutputCapabilitiesHandler", () => {
  it("calls api.getOutputCapabilities with pipelineId/stepId and returns its result", async () => {
    const response: NodeCapabilitiesResponse = { columns: [], capabilities: {} };
    let calledWith: [string, string | undefined] | undefined;
    const api = makeFakeApi({
      getOutputCapabilities: async (pipelineId: string, stepId?: string) => {
        calledWith = [pipelineId, stepId];
        return response;
      },
    });

    const result = await getOutputCapabilitiesHandler(api, {
      pipelineId: "pipeline-1",
      stepId: "step-1",
    });

    expect(calledWith).toEqual(["pipeline-1", "step-1"]);
    expect(result).toBe(response);
  });

  it("propagates a rejected api.getOutputCapabilities call as a rejected promise", async () => {
    const api = makeFakeApi({
      getOutputCapabilities: async () => {
        throw new HelioApiError(404, "/api/pipelines/pipeline-1/capabilities", "Unknown stepId");
      },
    });

    await expect(
      getOutputCapabilitiesHandler(api, { pipelineId: "pipeline-1", stepId: "bogus" }),
    ).rejects.toThrow(HelioApiError);
  });
});

describe("getOutputHistoryHandler (HEL-1274)", () => {
  const summary = { v: 1, rowCount: 3 };
  const history = {
    outputId: "output-1",
    compare: "previous_run",
    current: { capturedAt: "2026-10-05T10:00:00Z", rowCount: 3, value: 12 },
    baseline: { capturedAt: "2026-10-05T09:00:00Z", rowCount: 3, value: 10 },
    delta: 2,
    pct: 20,
    availableFrom: null,
    sparkline: [
      { capturedAt: "2026-10-05T09:00:00Z", value: 10 },
      { capturedAt: "2026-10-05T10:00:00Z", value: 12 },
    ],
    points: [
      {
        capturedAt: "2026-10-05T10:00:00Z",
        runId: "r2",
        triggerSource: "manual",
        rowCount: 3,
        summary,
      },
      {
        capturedAt: "2026-10-05T09:00:00Z",
        runId: "r1",
        triggerSource: "manual",
        rowCount: 3,
        summary,
      },
    ],
  } as unknown as OutputHistoryResponse;

  it("forwards args and drops points[].summary by default, leaving everything else identical", async () => {
    const calls: unknown[][] = [];
    const api = makeFakeApi({
      getOutputHistory: async (...args: unknown[]) => {
        calls.push(args);
        return history;
      },
    });

    const result = await getOutputHistoryHandler(api, {
      outputId: "output-1",
      limit: 30,
      since: "2026-10-05T00:00:00Z",
    });

    expect(calls).toEqual([["output-1", { limit: 30, since: "2026-10-05T00:00:00Z" }]]);
    expect(result.points.every((p) => !("summary" in p))).toBe(true);
    expect({ ...result, points: [] }).toEqual({ ...history, points: [] });
    expect(result.points.map((p) => p.runId)).toEqual(["r2", "r1"]);
  });

  it("returns the backend response unchanged with includeSummaries", async () => {
    const api = makeFakeApi({ getOutputHistory: async () => history });

    const result = await getOutputHistoryHandler(api, {
      outputId: "output-1",
      includeSummaries: true,
    });

    expect(result).toEqual(history);
  });

  it("omits resolved-point series by default and keeps it with includeSummaries (HEL-1277)", async () => {
    const series = {
      mode: "rows",
      x: "d",
      y: "v",
      agg: null,
      points: [["a", 1]],
      totalPoints: 1,
      downsampled: false,
    };
    const withSeries = {
      ...history,
      current: { ...history.current!, series },
      baseline: { ...history.baseline!, series },
    } as unknown as OutputHistoryResponse;
    const api = makeFakeApi({ getOutputHistory: async () => withSeries });

    const trimmed = await getOutputHistoryHandler(api, { outputId: "output-1" });
    expect("series" in trimmed.current!).toBe(false);
    expect("series" in trimmed.baseline!).toBe(false);
    expect(trimmed.current!.value).toBe(12);

    const full = await getOutputHistoryHandler(api, {
      outputId: "output-1",
      includeSummaries: true,
    });
    expect(full.current).toEqual(withSeries.current);
    expect(full.baseline).toEqual(withSeries.baseline);
  });

  it("propagates a HelioApiError", async () => {
    const err = new HelioApiError(404, "/api/outputs/nope/history", "Output not found");
    const api = makeFakeApi({
      getOutputHistory: async () => {
        throw err;
      },
    });

    await expect(getOutputHistoryHandler(api, { outputId: "nope" })).rejects.toBe(err);
  });
});
