/**
 * Shared test helpers of the `pipelinesHandlers*.test.ts` files, split from `pipelinesHandlers.test.ts` (HEL-1945).
 */

import type { HelioApi } from "../helioApi.js";
import type { OutputsResponse, PipelineSummaryResponse } from "../types.js";

export const summary: PipelineSummaryResponse = {
  id: "pipeline-1",
  name: "Revenue pipeline",
  roots: [{ id: "root-1", dataSourceId: "source-1", dataSourceName: "Source 1" }],
  lastRunStatus: null,
  lastRunAt: null,
  lastRunRowCount: null,
};

export function makeFakeApi(overrides: Partial<Record<keyof HelioApi, unknown>> = {}): HelioApi {
  const fake = {
    createPipeline: async () => summary,
    createDataSource: async () => {
      throw new Error("createDataSource not stubbed");
    },
    createRestDataSource: async () => {
      throw new Error("createRestDataSource not stubbed");
    },
    createSqlDataSource: async () => {
      throw new Error("createSqlDataSource not stubbed");
    },
    listOutputsByPipeline: async (): Promise<OutputsResponse> => ({ items: [] }),
    addPipelineRoot: async () => {
      throw new Error("addPipelineRoot not stubbed");
    },
    removePipelineRoot: async () => {
      throw new Error("removePipelineRoot not stubbed");
    },
    ...overrides,
  };
  return fake as unknown as HelioApi;
}
