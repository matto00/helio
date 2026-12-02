/**
 * `buildWorkspaceContext` pipelines carry Outputs, not an implicit output DataType (second half: analyze warnings, lane tree, degrade paths).
 *
 * Split from `context.test.ts` (HEL-1945); the describe titles and test names are unchanged.
 */

import { buildWorkspaceContext } from "./context.js";
import { HelioApi } from "./helioApi.js";
import type {
  OutputPanelPlacementResponse,
  OutputResponse,
  PipelineAnalyzeResponse,
  PipelineRunRecordResponse,
  PipelineSummaryResponse,
} from "./types.js";
import { page, baseFakeApi } from "./testing/contextFakeApi.js";

describe("buildWorkspaceContext — pipelines carry Outputs, not an implicit output DataType", () => {
  const summary: PipelineSummaryResponse = {
    id: "pipe-1",
    name: "Orders Pipeline",
    roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Orders" }],
    lastRunStatus: "success",
    lastRunAt: "2026-01-02T00:00:00Z",
    lastRunRowCount: 10,
  };

  const analyzeResponse: PipelineAnalyzeResponse = {
    id: "pipe-1",
    name: "Orders Pipeline",
    sourceSchemas: [{ rootId: "root-1", dataSourceName: "Orders", sourceSchema: [] }],
    steps: [
      {
        id: "step-1",
        position: 0,
        type: "filter",
        config: {},
        inputSchema: [],
        outputSchema: [{ name: "orderId", type: "string" }],
        validationError: null,
      },
    ],
    costVerdict: { autoRunnable: true, stepCount: 1, reasons: [], canRun: true },
    warnings: [],
    callerRole: "owner",
  };

  const output: OutputResponse = {
    id: "out-1",
    pipelineId: "pipe-1",
    nodeStepId: "step-1",
    ownerId: "owner-1",
    name: "Orders Table",
    kind: "table",
    config: {},
    schema: [{ name: "orderId", type: "string" }],
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
  };

  function fakeApiWithPipeline(overrides: Record<string, unknown> = {}) {
    return {
      ...baseFakeApi(),
      listPipelines: async () => [summary],
      analyzePipeline: async () => analyzeResponse,
      getPipelineRunHistory: async () => [] as PipelineRunRecordResponse[],
      listAllOutputs: async () => page([output]),
      listOutputPanels: async () =>
        [{ panelId: "panel-1", dashboardId: "dash-1" }] as OutputPanelPlacementResponse[],
      ...overrides,
    };
  }

  // HEL-1414: analyze warnings ride on the matching step entry (non-blocking hints).
  describe("per-step analyze warnings (HEL-1414)", () => {
    const stepTwo = { ...analyzeResponse.steps[0]!, id: "step-2", position: 1, type: "aggregate" };
    const warnedResponse: PipelineAnalyzeResponse = {
      ...analyzeResponse,
      steps: [analyzeResponse.steps[0]!, stepTwo],
      warnings: [
        {
          stepId: "step-2",
          code: "field-not-in-input-schema",
          message: "aggregate: field 'amount' not found",
        },
        {
          stepId: "step-2",
          code: "join-column-renamed",
          message: "lookup: right-side column 'x' collides",
        },
      ],
    };

    it.each([false, true])(
      "attaches {code,message} warnings to the matching step only (concise=%s)",
      async (concise) => {
        const context = await buildWorkspaceContext(
          fakeApiWithPipeline({
            analyzePipeline: async () => warnedResponse,
          }) as unknown as HelioApi,
          undefined,
          concise,
        );
        const steps = context.pipelines[0]!.steps;
        expect(steps[1]?.warnings).toEqual([
          { code: "field-not-in-input-schema", message: "aggregate: field 'amount' not found" },
          { code: "join-column-renamed", message: "lookup: right-side column 'x' collides" },
        ]);
        expect(steps[0]).not.toHaveProperty("warnings");
      },
    );

    it("GUARD: omits the key when no step has warnings", async () => {
      const context = await buildWorkspaceContext(fakeApiWithPipeline() as unknown as HelioApi);
      expect(context.pipelines[0]!.steps[0]).not.toHaveProperty("warnings");
    });

    it("GUARD: treats a response with no warnings field (older server) as none", async () => {
      const { warnings: _omit, ...legacy } = analyzeResponse;
      void _omit;
      const context = await buildWorkspaceContext(
        fakeApiWithPipeline({ analyzePipeline: async () => legacy }) as unknown as HelioApi,
      );
      expect(context.pipelines[0]!.steps[0]).not.toHaveProperty("warnings");
    });

    it("GUARD: concise omittedDetailKinds does not mention warnings", async () => {
      const context = await buildWorkspaceContext(
        fakeApiWithPipeline({ analyzePipeline: async () => warnedResponse }) as unknown as HelioApi,
        undefined,
        true,
      );
      expect(JSON.stringify(context.truncation.omittedDetailKinds)).not.toContain("warning");
    });
  });

  // HEL-914 task 6.6: the compact lane tree.
  it("reports laneTree with id/parentId/rootId/op/outputIds per node", async () => {
    const context = await buildWorkspaceContext(
      fakeApiWithPipeline({
        listPipelineSteps: async () => [
          { id: "step-0", type: "select", position: 0, config: {}, rootId: "root-1" },
          {
            id: "step-1",
            type: "rename",
            position: 0,
            config: {},
            parentStepId: "step-0",
            rootId: "root-1",
          },
        ],
      }) as unknown as HelioApi,
    );

    expect(context.pipelines[0]?.laneTree).toEqual([
      { id: "step-0", parentId: null, rootId: "root-1", op: "select", outputIds: [] },
      { id: "step-1", parentId: "step-0", rootId: "root-1", op: "rename", outputIds: ["out-1"] },
    ]);
  });

  it("degrades laneTree to [] (without affecting steps/outputs) when the steps read fails", async () => {
    const context = await buildWorkspaceContext(
      fakeApiWithPipeline({
        listPipelineSteps: async () => {
          throw new Error("boom");
        },
      }) as unknown as HelioApi,
    );

    expect(context.pipelines[0]?.laneTree).toEqual([]);
    expect(context.pipelines[0]?.stepsError).toBeUndefined();
    expect(context.pipelines[0]?.outputs).toHaveLength(1);
  });

  it("still degrades steps/stepsError on an analyze failure without dropping outputs", async () => {
    const context = await buildWorkspaceContext(
      fakeApiWithPipeline({
        analyzePipeline: async () => {
          throw new Error("analyze exploded");
        },
      }) as unknown as HelioApi,
    );
    const pipeline = context.pipelines[0];

    expect(pipeline?.steps).toEqual([]);
    expect(pipeline?.stepsError).toBe("analyze exploded");
    expect(pipeline?.outputs).toEqual([
      {
        id: "out-1",
        name: "Orders Table",
        kind: "table",
        nodeStepId: "step-1",
        rootId: null,
        schema: [{ name: "orderId", type: "string" }],
        placements: [{ dashboardId: "dash-1", panelId: "panel-1", controls: [] }],
      },
    ]);
  });
});
