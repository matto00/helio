/**
 * `buildWorkspaceContext` pipelines carry Outputs, not an implicit output DataType (first half of the describe).
 *
 * Split from `context.test.ts` (HEL-1945); the describe titles and test names are unchanged.
 */

import { buildWorkspaceContext, DEFAULT_BUDGET_BYTES } from "./context.js";
import { HelioApi } from "./helioApi.js";
import type {
  OutputPanelPlacementResponse,
  OutputResponse,
  PipelineAnalyzeResponse,
  PipelineRunRecordResponse,
  PipelineSummaryResponse,
} from "./types.js";
import { emptyPage, page, baseFakeApi } from "./testing/contextFakeApi.js";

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

  // HEL-907 evaluator-final round-2: the prior version of this test asserted the context
  // entry didn't expose outputDataTypeId/outputDataTypeName -- vacuous now that
  // PipelineSummaryResponse/PipelineAnalyzeResponse no longer HAVE those fields at all (CR1/CR5),
  // so the input could never carry them in the first place. Deleted rather than left as
  // evidence-shaped non-evidence (an assertion that can never fail).

  it("groups Outputs by pipelineId, carrying kind/schema/nodeStepId/placements", async () => {
    const context = await buildWorkspaceContext(fakeApiWithPipeline() as unknown as HelioApi);
    const pipeline = context.pipelines[0];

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

  // HEL-1193: each placement lists its output panel's controls, read from the dashboard export.
  it("lists each placement's controls (id/kind/column/label, no defaultValue) from the hosting dashboard's export", async () => {
    const context = await buildWorkspaceContext(
      fakeApiWithPipeline({
        getDashboardSnapshot: async () => ({
          panels: [
            {
              id: "other-panel",
              config: { controls: [{ id: "x", kind: "text", column: "c", label: "X" }] },
            },
            {
              id: "panel-1",
              config: {
                outputId: "out-1",
                controls: [
                  {
                    id: "c-1",
                    kind: "date-range",
                    column: "created_at",
                    label: "Created",
                    defaultValue: { from: "2026-01-01" },
                  },
                ],
              },
            },
          ],
        }),
      }) as unknown as HelioApi,
    );

    expect(context.pipelines[0]?.outputs[0]?.placements).toEqual([
      {
        dashboardId: "dash-1",
        panelId: "panel-1",
        controls: [{ id: "c-1", kind: "date-range", column: "created_at", label: "Created" }],
      },
    ]);
  });

  it("exports each distinct dashboard once even when several placements share it", async () => {
    const getDashboardSnapshot = jest.fn(async () => ({ panels: [] }));
    await buildWorkspaceContext(
      fakeApiWithPipeline({
        listAllOutputs: async () => page([output, { ...output, id: "out-9" }]),
        getDashboardSnapshot,
      }) as unknown as HelioApi,
    );

    expect(getDashboardSnapshot).toHaveBeenCalledTimes(1);
  });

  it("degrades a placement's controls to [] when the dashboard export fails, keeping the placement", async () => {
    const context = await buildWorkspaceContext(
      fakeApiWithPipeline({
        getDashboardSnapshot: async () => {
          throw new Error("export exploded");
        },
      }) as unknown as HelioApi,
    );

    expect(context.pipelines[0]?.outputs[0]?.placements).toEqual([
      { dashboardId: "dash-1", panelId: "panel-1", controls: [] },
    ]);
  });

  it("reports nodeStepId: null for a source-attached Output (nodeStepId absent on the wire)", async () => {
    const sourceOutput: OutputResponse = { ...output, id: "out-2", nodeStepId: undefined };
    const context = await buildWorkspaceContext(
      fakeApiWithPipeline({
        listAllOutputs: async () => page([sourceOutput]),
      }) as unknown as HelioApi,
    );

    expect(context.pipelines[0]?.outputs[0]?.nodeStepId).toBeNull();
  });

  // HEL-913 task 9.9/R12: a root-bound Output's rootId must be threaded through, never dropped
  // -- nodeStepId: null alone (the previous test) does not say WHICH root under multi-root.
  it("reports the real rootId (not null) for a root-bound Output on a named root", async () => {
    const rootBoundOutput: OutputResponse = {
      ...output,
      id: "out-3",
      nodeStepId: undefined,
      rootId: "root-42",
    };
    const context = await buildWorkspaceContext(
      fakeApiWithPipeline({
        listAllOutputs: async () => page([rootBoundOutput]),
      }) as unknown as HelioApi,
    );

    expect(context.pipelines[0]?.outputs[0]?.nodeStepId).toBeNull();
    expect(context.pipelines[0]?.outputs[0]?.rootId).toBe("root-42");
  });

  it("reports [] for outputs on a pipeline with none yet", async () => {
    const context = await buildWorkspaceContext(
      fakeApiWithPipeline({
        listAllOutputs: async () => emptyPage<OutputResponse>(),
      }) as unknown as HelioApi,
    );

    expect(context.pipelines[0]?.outputs).toEqual([]);
  });

  // HEL-1617: an Outputs-fetch failure degrades only `outputs`, with a signal.
  it("degrades every pipeline's outputs to [] and sets outputsError when the Outputs fetch fails", async () => {
    const context = await buildWorkspaceContext(
      fakeApiWithPipeline({
        listAllOutputs: async () => {
          throw new Error("outputs boom");
        },
      }) as unknown as HelioApi,
    );

    expect(context.pipelines).toHaveLength(1);
    expect(context.pipelines.every((p) => p.outputs.length === 0)).toBe(true);
    expect(context.outputsError).toBe("outputs boom");
  });

  it("keeps outputsError through concise mode and a tiny budget", async () => {
    const failing = () =>
      fakeApiWithPipeline({
        listAllOutputs: async () => {
          throw new Error("outputs boom");
        },
      }) as unknown as HelioApi;

    const concise = await buildWorkspaceContext(failing(), DEFAULT_BUDGET_BYTES, true);
    const tiny = await buildWorkspaceContext(failing(), 1);

    expect(concise.outputsError).toBe("outputs boom");
    expect(tiny.outputsError).toBe("outputs boom");
  });

  it("omits outputsError entirely when the Outputs fetch succeeds", async () => {
    const context = await buildWorkspaceContext(fakeApiWithPipeline() as unknown as HelioApi);

    expect(context).not.toHaveProperty("outputsError");
  });

  it("degrades one Output's placements to [] when listOutputPanels fails, without failing the whole call", async () => {
    const context = await buildWorkspaceContext(
      fakeApiWithPipeline({
        listOutputPanels: async () => {
          throw new Error("boom");
        },
      }) as unknown as HelioApi,
    );

    expect(context.pipelines[0]?.outputs[0]?.placements).toEqual([]);
    expect(context.pipelines[0]?.outputs[0]?.id).toBe("out-1");
  });

  it("fetches every page of Outputs when the caller has more than one page's worth", async () => {
    const outputsPage1 = Array.from({ length: 200 }, (_, i) => ({
      ...output,
      id: `out-${i}`,
      name: `Output ${i}`,
    }));
    const outputsPage2 = [{ ...output, id: "out-200", name: "Output 200" }];
    const calls: number[] = [];
    const fake = fakeApiWithPipeline({
      listAllOutputs: async (limit: number, offset: number) => {
        calls.push(offset);
        if (offset === 0) return { items: outputsPage1, total: 201, offset: 0, limit };
        return { items: outputsPage2, total: 201, offset, limit };
      },
    });

    const context = await buildWorkspaceContext(fake as unknown as HelioApi);

    expect(calls).toEqual([0, 200]);
    expect(context.pipelines[0]?.outputs).toHaveLength(201);
  });
});
