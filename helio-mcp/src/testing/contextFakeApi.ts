/**
 * Shared fakes of the `context*.test.ts` files: the minimal `HelioApi` fake `buildWorkspaceContext` needs and its
 * page helpers. Split from `context.test.ts` (HEL-1945).
 */

import { HelioApiError } from "../httpClient.js";
import type {
  AgentMemoryEntryResponse,
  DataSourceResponse,
  OutputPanelPlacementResponse,
  OutputResponse,
  Paged,
  PipelineShapeCatalogEntryResponse,
  PipelineSummaryResponse,
} from "../types.js";

/** `GET /api/pipelines/context-details` on a server that predates it. */
export const notFound = async (): Promise<never> => {
  throw new HelioApiError(404, "https://helio.test/api/pipelines/context-details", "404 Not Found");
};

export function emptyPage<T>(): Paged<T> {
  return { items: [], total: 0, offset: 0, limit: 200 };
}

export function page<T>(items: T[]): Paged<T> {
  return { items, total: items.length, offset: 0, limit: 200 };
}

/** A minimal fake covering every call `buildWorkspaceContext` makes. Individual tests override
 *  specific methods to exercise degrade paths / real data. */
export function baseFakeApi(): Record<string, unknown> {
  return {
    listDataSources: async () => emptyPage<DataSourceResponse>(),
    listDashboards: async () => emptyPage(),
    listPipelines: async () => [] as PipelineSummaryResponse[],
    listPipelineShapes: async () => [] as PipelineShapeCatalogEntryResponse[],
    listAllOutputs: async () => emptyPage<OutputResponse>(),
    listOutputPanels: async () => [] as OutputPanelPlacementResponse[],
    getAgentPreferences: async () => ({ extras: {} }),
    listAgentMemory: async () => [] as AgentMemoryEntryResponse[],
    listConnectorInstances: async () => [],
    // HEL-1619: an older server -- the per-pipeline reads below are what these tests exercise.
    getPipelineContextDetails: notFound,
    getPipelineContextAnalyze: notFound,
  };
}
