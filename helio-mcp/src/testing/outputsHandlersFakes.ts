/**
 * Shared test helpers of the `outputsHandlers*.test.ts` files, split from `outputsHandlers.test.ts` (HEL-1945).
 */

import type { HelioApi } from "../helioApi.js";
import type { OutputResponse } from "../types.js";

export function makeFakeApi(overrides: Partial<Record<keyof HelioApi, unknown>> = {}): HelioApi {
  const fake = {
    createOutput: async () => {
      throw new Error("createOutput not stubbed");
    },
    updateOutput: async () => {
      throw new Error("updateOutput not stubbed");
    },
    deleteOutput: async () => {
      throw new Error("deleteOutput not stubbed");
    },
    listOutputsByPipeline: async () => {
      throw new Error("listOutputsByPipeline not stubbed");
    },
    listAllOutputs: async () => {
      throw new Error("listAllOutputs not stubbed");
    },
    getOutput: async () => {
      throw new Error("getOutput not stubbed");
    },
    getOutputRows: async () => {
      throw new Error("getOutputRows not stubbed");
    },
    listOutputPanels: async () => {
      throw new Error("listOutputPanels not stubbed");
    },
    getOutputAssertionStatus: async () => {
      throw new Error("getOutputAssertionStatus not stubbed");
    },
    previewOutputs: async () => {
      throw new Error("previewOutputs not stubbed");
    },
    getOutputHistory: async () => {
      throw new Error("getOutputHistory not stubbed");
    },
    getOutputCapabilities: async () => {
      throw new Error("getOutputCapabilities not stubbed");
    },
    ...overrides,
  };
  return fake as unknown as HelioApi;
}

export const output: OutputResponse = {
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
