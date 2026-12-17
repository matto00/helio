// Outputs slice state shape, initial state and error helpers (split out of outputsSlice.ts, HEL-1966; moved verbatim, helpers gain `export`).

import { isAxiosError } from "axios";

import { extractStepConfigError } from "../services/stepConfigError";
import type { NodeCapabilities, Output, RunResult } from "../types/output";

/** Matches `pipelinesSlice.ts`'s existing error-extraction pattern (design D4):
 *  the backend's `ErrorResponse(message)` always uses the `message` field name. */
export function extractErrorMessage(err: unknown, fallback: string): string {
  if (isAxiosError(err) && typeof err.response?.data?.message === "string") {
    return err.response.data.message;
  }
  return fallback;
}

/** HEL-1147: a step-configuration 422 surfaces its clean `reason`; every other failure keeps this
 *  slice's own extraction. */
export function previewFailureMessage(err: unknown, fallback: string): string {
  return extractStepConfigError(err)?.reason ?? extractErrorMessage(err, fallback);
}

export type AsyncStatus = "idle" | "loading" | "succeeded" | "failed";

/** Capabilities cache is keyed by `${pipelineId}:${stepId ?? "root"}` — one
 *  entry per node, shared by every Output sheet/rail chip open against that
 *  node. */
export function capabilitiesCacheKey(pipelineId: string, stepId?: string): string {
  return `${pipelineId}:${stepId ?? "root"}`;
}

export interface OutputsState {
  byPipeline: Record<string, Output[]>;
  listStatus: Record<string, AsyncStatus>;
  listError: Record<string, string | null>;

  capabilities: Record<string, NodeCapabilities>;
  capabilitiesStatus: Record<string, AsyncStatus>;

  /** Preview cache keyed by `outputId` for saved Outputs, or `step:<stepId>`
   *  for an unsaved Output previewing its target step (design.md decision
   *  5/6a). Shared by rail thumbnails and the Output sheet via
   *  `usePipelinePreviewCache`. */
  previewByKey: Record<string, RunResult>;
  previewStatus: Record<string, AsyncStatus>;
  previewError: Record<string, string | null>;

  /** Monotonically increasing token per preview key — a stale in-flight
   *  request's `.then` compares its captured token against the latest before
   *  writing the cache, so an out-of-order response never clobbers a newer
   *  one (HEL-681). */
  previewRequestToken: Record<string, number>;

  saveStatus: AsyncStatus;
  saveError: string | null;

  /** HEL-503 design.md D3 — every Output the caller owns, ACROSS all pipelines, populated via
   *  the existing paginating client `listAllOutputs()`. `byPipeline` is per-pipeline and is NOT
   *  sufficient for a global index: reading it would mean issuing one fetch per pipeline (or
   *  silently searching only whichever pipelines happen to already be loaded). */
  allItems: Output[];
  allStatus: AsyncStatus;
  allError: string | null;
  /** The newest all-Outputs read; only its answer may write `allItems` (an older one landing late is dropped). */
  allRequestId: string | null;
}

export const initialState: OutputsState = {
  byPipeline: {},
  listStatus: {},
  listError: {},
  capabilities: {},
  capabilitiesStatus: {},
  previewByKey: {},
  previewStatus: {},
  previewError: {},
  previewRequestToken: {},
  saveStatus: "idle",
  saveError: null,
  allItems: [],
  allStatus: "idle",
  allError: null,
  allRequestId: null,
};
