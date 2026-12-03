/**
 * HEL-907 tasks.md 3.8/5.2 — MCP-side unit tests for the slimmed
 * `get_workspace_context` (design.md Decision 6): types/metrics dropped
 * entirely, pipelines summarized by their Outputs (kind/schema/placements),
 * sources by `inferredSchema`. Supersedes the pre-HEL-907 test file, which
 * exercised `sanitizeSampleRows`/`computeColumnStats`/`classifySemanticRole`/
 * `computeJoinHints`/the tiered budget shed order — all deleted along with
 * the DataType-based sample-row/column-stats machinery they served (there is
 * no more per-column row data in this endpoint to compute statistics or join
 * hints over).
 */

import {
  applyBudget,
  buildWorkspaceContext,
  DEFAULT_BUDGET_BYTES,
  paginationTruncatedResources,
  rankMemoryEntries,
  type WorkspaceContext,
} from "./context.js";
import { HelioApi } from "./helioApi.js";
import type { AgentMemoryEntryResponse, DataSourceResponse } from "./types.js";
import { page, baseFakeApi } from "./testing/contextFakeApi.js";

describe("buildWorkspaceContext — shape (HEL-907 design.md Decision 6)", () => {
  it("has no dataTypes or metrics field on the returned context", async () => {
    const context = await buildWorkspaceContext(baseFakeApi() as unknown as HelioApi);

    expect(context).not.toHaveProperty("dataTypes");
    expect(context).not.toHaveProperty("metrics");
    expect(context).not.toHaveProperty("joinHints");
  });

  it("counts carries only dataSources/pipelines/dashboards, not dataTypes", async () => {
    const context = await buildWorkspaceContext(baseFakeApi() as unknown as HelioApi);

    expect(context.counts).toEqual({ dataSources: 0, pipelines: 0, dashboards: 0 });
  });

  it("maps a data source's inferredSchema fields to {name, type} pairs", async () => {
    const source: DataSourceResponse = {
      id: "src-1",
      name: "Orders",
      type: "csv",
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      inferredSchema: [
        { name: "orderId", displayName: "Order Id", dataType: "string", nullable: false },
        { name: "amount", displayName: "Amount", dataType: "float", nullable: true },
      ],
    };
    const fake = { ...baseFakeApi(), listDataSources: async () => page([source]) };

    const context = await buildWorkspaceContext(fake as unknown as HelioApi);

    expect(context.dataSources).toEqual([
      {
        id: "src-1",
        name: "Orders",
        type: "csv",
        tag: null,
        inferredSchema: [
          { name: "orderId", type: "string" },
          { name: "amount", type: "float" },
        ],
      },
    ]);
  });

  it("reports [] for inferredSchema when the source has never had its schema inferred", async () => {
    const source: DataSourceResponse = {
      id: "src-1",
      name: "Orders",
      type: "csv",
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      inferredSchema: [],
    };
    const fake = { ...baseFakeApi(), listDataSources: async () => page([source]) };

    const context = await buildWorkspaceContext(fake as unknown as HelioApi);

    expect(context.dataSources[0]?.inferredSchema).toEqual([]);
  });

  it("defaults a missing inferredSchema to [] (defensive: the contract makes it required)", async () => {
    const source = {
      id: "src-1",
      name: "Orders",
      type: "csv",
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
    } as unknown as DataSourceResponse;
    const fake = { ...baseFakeApi(), listDataSources: async () => page([source]) };

    const context = await buildWorkspaceContext(fake as unknown as HelioApi);

    expect(context.dataSources[0]?.inferredSchema).toEqual([]);
  });
});

describe("buildWorkspaceContext — agentContext wiring (HEL-521, carried forward)", () => {
  it("degrades agentContext.preferences to the empty default when getAgentPreferences fails", async () => {
    const fake = {
      ...baseFakeApi(),
      getAgentPreferences: async () => {
        throw new Error("boom");
      },
    };

    const context = await buildWorkspaceContext(fake as unknown as HelioApi);

    expect(context.agentContext.preferences).toEqual({ extras: {} });
    expect(context.counts).toEqual({ dataSources: 0, pipelines: 0, dashboards: 0 });
  });

  it("reports agentContext.memory ranked most-recently-used first (rankMemoryEntries)", () => {
    const entries: AgentMemoryEntryResponse[] = [
      { id: "a", createdAt: "2026-01-01T00:00:00Z" } as AgentMemoryEntryResponse,
      {
        id: "b",
        createdAt: "2026-01-01T00:00:00Z",
        lastUsedAt: "2026-01-02T00:00:00Z",
      } as AgentMemoryEntryResponse,
    ];

    expect(rankMemoryEntries(entries).map((e) => e.id)).toEqual(["b", "a"]);
  });
});

describe("buildWorkspaceContext — connectors wiring (HEL-828, carried forward)", () => {
  it("degrades connectors to [] when listConnectorInstances rejects", async () => {
    const fake = {
      ...baseFakeApi(),
      listConnectorInstances: async () => {
        throw new Error("boom");
      },
    };

    const context = await buildWorkspaceContext(fake as unknown as HelioApi);

    expect(context.connectors).toEqual([]);
  });
});

describe("paginationTruncatedResources", () => {
  it("reports only the resources whose fetched page is smaller than the reported total", () => {
    const result = paginationTruncatedResources(
      { items: [1, 2], total: 5 },
      { items: [1], total: 1 },
    );

    expect(result).toEqual(["dataSources"]);
  });

  it("reports [] when every resource's page covers its whole total", () => {
    const result = paginationTruncatedResources({ items: [1], total: 1 }, { items: [], total: 0 });

    expect(result).toEqual([]);
  });
});

describe("applyBudget (HEL-907 design.md Decision 6 — no tiered shed order)", () => {
  const minimalContext: WorkspaceContext = {
    generatedAt: "2026-01-01T00:00:00Z",
    counts: { dataSources: 0, pipelines: 0, dashboards: 0 },
    dataSources: [],
    pipelines: [],
    dashboards: [],
    pipelineShapes: [],
    truncation: {
      applied: false,
      budgetBytes: 0,
      estimatedSizeBytes: 0,
      structuralFloorExceedsBudget: false,
      paginationTruncatedResources: [],
      omittedDetailKinds: [],
      page: {
        dataSources: { offset: 0, returned: 0, total: 0 },
        pipelines: { offset: 0, returned: 0, total: 0 },
      },
    },
    agentContext: { preferences: { extras: {} }, memory: [] },
    connectors: [],
  };

  it("reports applied: false and structuralFloorExceedsBudget: false when the context fits", () => {
    const result = applyBudget(minimalContext, DEFAULT_BUDGET_BYTES, []);

    expect(result.truncation.applied).toBe(false);
    expect(result.truncation.structuralFloorExceedsBudget).toBe(false);
  });

  it("reports structuralFloorExceedsBudget: true, without dropping any resource, when even the slim shape exceeds budget", () => {
    const result = applyBudget(minimalContext, 1, []);

    expect(result.truncation.structuralFloorExceedsBudget).toBe(true);
    expect(result.dataSources).toEqual(minimalContext.dataSources);
    expect(result.pipelines).toEqual(minimalContext.pipelines);
  });

  it("HEL-1765: the floor is the non-paged sections alone; one source is still returned when any remain", () => {
    // Moved from "even the slim shape exceeds budget": paging means entities can now be left for the next page, so the
    // flag reports only that the always-returned sections exceed the budget.
    const withSources: WorkspaceContext = {
      ...minimalContext,
      counts: { dataSources: 2, pipelines: 0, dashboards: 0 },
      dataSources: [
        { id: "a", name: "A", type: "csv", tag: null, inferredSchema: [] },
        { id: "b", name: "B", type: "csv", tag: null, inferredSchema: [] },
      ],
    };
    const result = applyBudget(withSources, 1, []);

    expect(result.truncation.structuralFloorExceedsBudget).toBe(true);
    expect(result.dataSources.map((s) => s.id)).toEqual(["a"]);
    expect(result.truncation.page.next).toEqual({ dataSourceOffset: 1, pipelineOffset: 0 });
  });

  it("threads paginationTruncatedResources through unchanged", () => {
    const result = applyBudget(minimalContext, DEFAULT_BUDGET_BYTES, ["dataSources"]);

    expect(result.truncation.paginationTruncatedResources).toEqual(["dataSources"]);
  });
});
