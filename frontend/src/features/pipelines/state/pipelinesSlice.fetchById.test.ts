import {
  analyzePipeline,
  fetchPipelineById,
  fetchPipelineSteps,
  pipelinesReducer,
  updatePipeline,
} from "./pipelinesSlice";
import * as pipelineService from "../services/pipelineService";
import type { PipelineAnalyzeResponse, PipelineStep, PipelineSummary } from "../types/pipelineStep";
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
const getPipelineByIdMock = jest.mocked(pipelineService.getPipelineById);
const getPipelineStepsMock = jest.mocked(pipelineService.getPipelineSteps);
const updatePipelineMock = jest.mocked(pipelineService.updatePipeline);
const analyzePipelineMock = jest.mocked(pipelineService.analyzePipeline);

describe("fetchPipelineById thunk", () => {
  beforeEach(() => {
    getPipelineByIdMock.mockReset();
  });

  it("dispatches fulfilled with pipeline summary on success", async () => {
    getPipelineByIdMock.mockResolvedValueOnce(samplePipelineSummary);

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = fetchPipelineById("p-1");

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "pipelines/fetchPipelineById/fulfilled",
    );
    expect(fulfilledCall).toBeDefined();
    expect(fulfilledCall?.[0].payload).toEqual(samplePipelineSummary);
  });

  it("dispatches rejected on service error", async () => {
    getPipelineByIdMock.mockRejectedValueOnce(new Error("not found"));

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = fetchPipelineById("p-1");

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    const rejectedCall = calls.find(
      ([action]) => action.type === "pipelines/fetchPipelineById/rejected",
    );
    expect(rejectedCall).toBeDefined();
  });
});

// ── Task 4.2 — fetchPipelineSteps thunk ─────────────────────────────────────

const sampleStep: PipelineStep = {
  id: "step-1",
  pipelineId: "p-1",
  position: 0,
  type: "filter",
  config: { combinator: "AND", conditions: [] },
  createdAt: "2026-05-01T10:00:00Z",
  updatedAt: "2026-05-01T10:00:00Z",
};

describe("fetchPipelineSteps reducer", () => {
  it("sets stepsStatus to loading on pending", () => {
    const nextState = pipelinesReducer(undefined, fetchPipelineSteps.pending("req-1", "p-1"));
    expect(nextState.stepsStatus["p-1"]).toBe("loading");
    expect(nextState.stepsError["p-1"]).toBeNull();
  });

  it("stores steps keyed by pipelineId on fulfilled", () => {
    const nextState = pipelinesReducer(
      undefined,
      fetchPipelineSteps.fulfilled({ pipelineId: "p-1", steps: [sampleStep] }, "req-1", "p-1"),
    );
    expect(nextState.stepsStatus["p-1"]).toBe("succeeded");
    expect(nextState.steps["p-1"]).toHaveLength(1);
    expect(nextState.steps["p-1"][0].id).toBe("step-1");
  });

  it("stores empty steps array on fulfilled with empty response", () => {
    const nextState = pipelinesReducer(
      undefined,
      fetchPipelineSteps.fulfilled({ pipelineId: "p-1", steps: [] }, "req-1", "p-1"),
    );
    expect(nextState.steps["p-1"]).toEqual([]);
    expect(nextState.stepsError["p-1"]).toBeNull();
  });

  it("sets stepsStatus to failed on rejected", () => {
    const nextState = pipelinesReducer(
      undefined,
      fetchPipelineSteps.rejected(null, "req-1", "p-1", "Failed to load pipeline steps."),
    );
    expect(nextState.stepsStatus["p-1"]).toBe("failed");
    expect(nextState.stepsError["p-1"]).toBe("Failed to load pipeline steps.");
  });
});

describe("fetchPipelineSteps thunk", () => {
  beforeEach(() => {
    getPipelineStepsMock.mockReset();
  });

  it("dispatches fulfilled with steps on success", async () => {
    getPipelineStepsMock.mockResolvedValueOnce([sampleStep]);

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = fetchPipelineSteps("p-1");

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "pipelines/fetchPipelineSteps/fulfilled",
    );
    expect(fulfilledCall).toBeDefined();
    expect(fulfilledCall?.[0].payload).toEqual({ pipelineId: "p-1", steps: [sampleStep] });
  });

  it("dispatches fulfilled with empty array when no steps", async () => {
    getPipelineStepsMock.mockResolvedValueOnce([]);

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = fetchPipelineSteps("p-1");

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "pipelines/fetchPipelineSteps/fulfilled",
    );
    expect(fulfilledCall).toBeDefined();
    expect(fulfilledCall?.[0].payload).toEqual({ pipelineId: "p-1", steps: [] });
  });
});

// ── Task 4.3 — updatePipeline thunk ─────────────────────────────────────────

const updatedPipeline: PipelineSummary = { ...samplePipelineSummary, name: "Renamed Pipeline" };

describe("updatePipeline reducer", () => {
  it("sets updateStatus to loading on pending", () => {
    const nextState = pipelinesReducer(
      undefined,
      updatePipeline.pending("req-1", { id: "p-1", name: "Renamed Pipeline" }),
    );
    expect(nextState.updateStatus).toBe("loading");
    expect(nextState.updateError).toBeNull();
  });

  it("updates currentPipeline and sets updateStatus to succeeded on fulfilled", () => {
    const nextState = pipelinesReducer(
      undefined,
      updatePipeline.fulfilled(updatedPipeline, "req-1", { id: "p-1", name: "Renamed Pipeline" }),
    );
    expect(nextState.updateStatus).toBe("succeeded");
    expect(nextState.currentPipeline).toEqual(updatedPipeline);
    expect(nextState.updateError).toBeNull();
  });

  it("sets updateStatus to failed and updateError on rejected", () => {
    const nextState = pipelinesReducer(
      undefined,
      updatePipeline.rejected(
        null,
        "req-1",
        { id: "p-1", name: "Renamed Pipeline" },
        "Failed to update pipeline.",
      ),
    );
    expect(nextState.updateStatus).toBe("failed");
    expect(nextState.updateError).toBe("Failed to update pipeline.");
  });
});

describe("updatePipeline thunk", () => {
  beforeEach(() => {
    updatePipelineMock.mockReset();
  });

  it("dispatches fulfilled with updated pipeline on success", async () => {
    updatePipelineMock.mockResolvedValueOnce(updatedPipeline);

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = updatePipeline({ id: "p-1", name: "Renamed Pipeline" });

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "pipelines/updatePipeline/fulfilled",
    );
    expect(fulfilledCall).toBeDefined();
    expect(fulfilledCall?.[0].payload).toEqual(updatedPipeline);
  });

  it("dispatches rejected on service error", async () => {
    updatePipelineMock.mockRejectedValueOnce(new Error("server error"));

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = updatePipeline({ id: "p-1", name: "Renamed Pipeline" });

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    const rejectedCall = calls.find(
      ([action]) => action.type === "pipelines/updatePipeline/rejected",
    );
    expect(rejectedCall).toBeDefined();
  });
});

// ── Task 4.1 — analyzePipeline thunk ─────────────────────────────────────────

const sampleAnalyzeResponse: PipelineAnalyzeResponse = {
  id: "p-1",
  name: "Sales Pipeline",
  sourceSchemas: [
    {
      rootId: "root-1",
      sourceSchema: [
        { name: "order_id", type: "string" },
        { name: "amount", type: "number" },
      ],
    },
  ],
  steps: [
    {
      id: "step-1",
      position: 0,
      type: "select",
      config: { fields: ["order_id"] },
      inputSchema: [
        { name: "order_id", type: "string" },
        { name: "amount", type: "number" },
      ],
      outputSchema: [{ name: "order_id", type: "string" }],
    },
  ],
  costVerdict: { autoRunnable: true, stepCount: 1, reasons: [], canRun: true },
  callerRole: "owner",
  warnings: [],
};

describe("analyzePipeline reducer", () => {
  it("sets analyzeStatus to loading on pending", () => {
    const nextState = pipelinesReducer(undefined, analyzePipeline.pending("req-1", "p-1"));
    expect(nextState.analyzeStatus["p-1"]).toBe("loading");
    expect(nextState.analyzeError["p-1"]).toBeNull();
  });

  it("stores analyzeResult keyed by pipelineId on fulfilled", () => {
    const nextState = pipelinesReducer(
      undefined,
      analyzePipeline.fulfilled(
        { pipelineId: "p-1", result: sampleAnalyzeResponse },
        "req-1",
        "p-1",
      ),
    );
    expect(nextState.analyzeStatus["p-1"]).toBe("succeeded");
    expect(nextState.analyzeResult["p-1"]).toEqual(sampleAnalyzeResponse);
    expect(nextState.analyzeError["p-1"]).toBeNull();
  });

  it("sets analyzeStatus to failed on rejected", () => {
    const nextState = pipelinesReducer(
      undefined,
      analyzePipeline.rejected(null, "req-1", "p-1", "Failed to analyze pipeline."),
    );
    expect(nextState.analyzeStatus["p-1"]).toBe("failed");
    expect(nextState.analyzeError["p-1"]).toBe("Failed to analyze pipeline.");
  });
});

describe("analyzePipeline thunk", () => {
  beforeEach(() => {
    analyzePipelineMock.mockReset();
  });

  it("dispatches fulfilled with result on success", async () => {
    analyzePipelineMock.mockResolvedValueOnce(sampleAnalyzeResponse);

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = analyzePipeline("p-1");

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string; payload?: unknown }]>;
    const fulfilledCall = calls.find(
      ([action]) => action.type === "pipelines/analyzePipeline/fulfilled",
    );
    expect(fulfilledCall).toBeDefined();
    expect(fulfilledCall?.[0].payload).toEqual({
      pipelineId: "p-1",
      result: sampleAnalyzeResponse,
    });
  });

  it("dispatches rejected on service error", async () => {
    analyzePipelineMock.mockRejectedValueOnce(new Error("network error"));

    const dispatch = jest.fn();
    const getState = jest.fn();
    const thunk = analyzePipeline("p-1");

    await thunk(dispatch, getState, undefined);

    const calls = dispatch.mock.calls as Array<[{ type: string }]>;
    const rejectedCall = calls.find(
      ([action]) => action.type === "pipelines/analyzePipeline/rejected",
    );
    expect(rejectedCall).toBeDefined();
  });
});
