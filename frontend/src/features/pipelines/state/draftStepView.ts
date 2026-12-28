// draftStepView -- HEL-1631 (design.md D3): the displayed status of each step while a draft exists. A pure mapping from the
// evaluator's node, the server transport's state and the step's last good frame to
// `ok | error | pending | stale | notPreviewed`, plus the frame, count and message to show with it.

import type { Frame, NodeResult, WalkResult } from "../evaluator";
import type { DraftPreviewUnavailableReason } from "../types/draftPreview";
import { rootCauseOf } from "./draftEvaluation";
import {
  NO_SAMPLE_COPY,
  notPreviewedAi,
  tooLargeJoinCopy,
  unavailableCopy,
  type NotPreviewedReason,
} from "./draftViewText";
import type { NodeSample } from "./nodeSample";

export { NOT_PREVIEWED_AI } from "./draftViewText";
export type { NotPreviewedReason };

/** `waiting` (HEL-2288): the node reads a source billed per read and there is no sample to show it from. */
export type DraftDisplayStatus = "ok" | "error" | "pending" | "stale" | "notPreviewed" | "waiting";

export interface DraftStepView {
  status: DraftDisplayStatus;
  /** The count to show: current when `frameStale` is false, the last good one otherwise; `null` when never known. */
  count: number | null;
  /** The rows to show for this step (a client frame, or the server's `rows` line for the focused step). */
  rows: Frame | null;
  /** The count/rows are the last good ones, not the current draft's. */
  frameStale: boolean;
  message: string | null;
  /** The server's `rows` line for this step was cut at its 1,000-row cap (HEL-1705): the frame is a sample of the step's output.
   *  Absent for a client frame, whose truncation is the root sample's (`sampleTruncated`). */
  truncated?: boolean;
  /** Why a `notPreviewed` step has no rows. */
  reason?: NotPreviewedReason;
}

export type ServerStepResult =
  | { kind: "ok"; count: number }
  | { kind: "error"; message: string }
  | { kind: "unavailable"; reason: DraftPreviewUnavailableReason };

/** What the HEL-1630 transport has answered for the CURRENT request, and whether that request has ended. */
export interface TransportView {
  /** A request for the current draft is queued, in flight or waiting out a 429. */
  pending: boolean;
  results: ReadonlyMap<string, ServerStepResult>;
  /** The `rows` lines, decoded, by step id: the step the request asked rows of, then each further `rowsStepIds` id (HEL-1705).
   *  `truncated` is the line's own flag (more than the 1,000 rows shown existed). */
  rows: ReadonlyMap<string, TransportRows>;
  /** The request ended without an answer for the step: a failure, or the request was over a cap. */
  failure: { kind: "failed" | "tooLarge"; message: string } | null;
}

export interface TransportRows {
  rows: Frame;
  truncated: boolean;
}

export const NO_TRANSPORT: TransportView = {
  pending: false,
  results: new Map(),
  rows: new Map(),
  failure: null,
};

export interface GoodFrame {
  count: number;
  rows: Frame | null;
  /** The frame was a server `rows` line cut at its cap (HEL-1705). */
  truncated?: boolean;
}

const PENDING_SAMPLE = "Loading a sample of the source…";

const NO_SAMPLE = /^root '.*' has no frame$/;

export interface ViewInput {
  stepId: string;
  node: NodeResult | undefined;
  walk: WalkResult;
  transport: TransportView;
  lastGood: GoodFrame | undefined;
  /** Root sample state, for a step whose root has no frame yet. */
  sampleLoading: boolean;
  /** HEL-2288: the step's sample state when it reads a source billed per read; absent for every other step. */
  billed?: NodeSample;
  /** A draft exists (the default); without one the words do not mention it. */
  hasDraft?: boolean;
  /** Steps only the server can evaluate are asked for (the default). False for a viewer without a draft. */
  serverPreview?: boolean;
  sourceName?: (sourceId: string) => string;
}

const stale = (good: GoodFrame | undefined) => ({
  count: good?.count ?? null,
  rows: good?.rows ?? null,
  frameStale: good !== undefined,
  truncated: good?.truncated === true,
});

/** HEL-2288: a billed node without a usable sample shows no rows, whatever the walk made of the rows it lacks. */
function viewWithoutSample(
  billed: NodeSample,
  lastGood: GoodFrame | undefined,
  sourceName: (sourceId: string) => string,
): DraftStepView | null {
  switch (billed.state) {
    case "noSample":
      return {
        status: "notPreviewed",
        ...stale(undefined),
        reason: "noSample",
        message: NO_SAMPLE_COPY,
      };
    case "tooLargeJoin":
      return {
        status: "notPreviewed",
        ...stale(undefined),
        reason: "tooLargeJoin",
        message: tooLargeJoinCopy(sourceName(billed.tooLargeSourceId ?? "")),
      };
    case "failed":
    case "waiting":
      return { status: "waiting", ...stale(undefined), message: null };
    case "loading":
      return { status: "pending", ...stale(lastGood), message: PENDING_SAMPLE };
    case "ready":
      return null;
  }
}

export function mapStepView(input: ViewInput): DraftStepView {
  const { stepId, node, walk, transport, lastGood, sampleLoading, billed } = input;
  const hasDraft = input.hasDraft !== false;
  if (billed !== undefined) {
    const blocked = viewWithoutSample(billed, lastGood, input.sourceName ?? (() => ""));
    if (blocked !== null) return blocked;
  }
  if (node === undefined) {
    return { status: "ok", count: null, rows: null, frameStale: false, message: null };
  }
  switch (node.status) {
    case "ok":
    case "disabled":
      return { status: "ok", count: node.count, rows: node.rows, frameStale: false, message: null };
    case "notPreviewed":
      return {
        status: "notPreviewed",
        ...stale(undefined),
        reason: "ai",
        message: notPreviewedAi(hasDraft),
      };
    case "error":
      if (NO_SAMPLE.test(node.message)) {
        return sampleLoading
          ? { status: "pending", ...stale(lastGood), message: PENDING_SAMPLE }
          : {
              status: "error",
              ...stale(lastGood),
              message: "No sample of this source is cached, so it cannot be previewed here.",
            };
      }
      return { status: "error", ...stale(lastGood), message: node.message };
    case "blocked":
    case "needsServer": {
      const cause = rootCauseOf(walk.nodes, stepId);
      if (cause.node?.status === "error") {
        return { status: "stale", ...stale(lastGood), message: "an earlier step has an error" };
      }
      if (cause.node?.status === "notPreviewed") {
        return {
          status: "notPreviewed",
          ...stale(undefined),
          reason: "ai",
          message: notPreviewedAi(hasDraft),
        };
      }
      if (input.serverPreview === false) {
        return {
          status: "notPreviewed",
          ...stale(undefined),
          reason: "other",
          message: NO_SAMPLE_COPY,
        };
      }
      return mapServerResolved(stepId, transport, lastGood, hasDraft);
    }
  }
}

function mapServerResolved(
  stepId: string,
  transport: TransportView,
  lastGood: GoodFrame | undefined,
  hasDraft: boolean,
): DraftStepView {
  const result = transport.results.get(stepId);
  if (result?.kind === "ok") {
    const line = transport.rows.get(stepId);
    const rows = line?.rows ?? null;
    return {
      status: "ok",
      count: result.count,
      rows: rows ?? lastGood?.rows ?? null,
      frameStale: rows === null && lastGood?.rows != null,
      message: null,
      // HEL-1732: with no rows line the shown rows are the last good frame's, so its cut flag travels with them.
      truncated: line !== undefined ? line.truncated : lastGood?.truncated === true,
    };
  }
  if (result?.kind === "error") {
    return { status: "error", ...stale(lastGood), message: result.message };
  }
  if (result?.kind === "unavailable") {
    const copy = unavailableCopy(result.reason, hasDraft);
    return result.reason === "downstreamOfError"
      ? { status: "stale", ...stale(lastGood), ...copy }
      : { status: "notPreviewed", ...stale(undefined), ...copy };
  }
  if (transport.failure !== null) {
    return { status: "error", ...stale(lastGood), message: transport.failure.message };
  }
  return {
    status: "pending",
    ...stale(lastGood),
    message: "Updating on the server…",
  };
}

const hasFrame = (n: NodeResult | undefined): n is Extract<NodeResult, { rows: Frame }> =>
  n !== undefined && (n.status === "ok" || n.status === "disabled");

export interface ViewTracker {
  /** Forget every remembered frame (the draft ended). */
  reset: () => void;
  /** The view of every step of `walk`. Remembers each step's latest good frame, seeded from `baseWalk` for a step the
   *  draft has not computed yet, so a step downstream of a new error keeps the frame it had. Idempotent for the same
   *  inputs, so it is safe to call from a memo. */
  derive: (
    walk: WalkResult,
    baseWalk: WalkResult | null,
    transport: TransportView,
    sampleLoading: boolean,
    page?: ViewPage,
  ) => Map<string, DraftStepView>;
}

/** HEL-2288: what the views of billed nodes need from the page. */
export interface ViewPage {
  hasDraft: boolean;
  billed: ReadonlyMap<string, NodeSample>;
  serverPreview: boolean;
  sourceName: (sourceId: string) => string;
}

export function createViewTracker(): ViewTracker {
  const good = new Map<string, GoodFrame>();
  let inDraft = false;
  const reset = () => {
    good.clear();
    inDraft = false;
  };
  return {
    reset,
    derive(walk, baseWalk, transport, sampleLoading, page) {
      const hasDraft = page?.hasDraft !== false;
      // A draft that ends takes its frames with it, also when the page keeps walking the saved steps.
      if (inDraft && !hasDraft) good.clear();
      inDraft = hasDraft;
      if (baseWalk !== null) {
        for (const [id, node] of baseWalk.nodes) {
          if (!good.has(id) && hasFrame(node)) good.set(id, { count: node.count, rows: node.rows });
        }
      }
      const views = new Map<string, DraftStepView>();
      for (const id of walk.order) {
        const view = mapStepView({
          stepId: id,
          node: walk.nodes.get(id),
          walk,
          transport,
          lastGood: good.get(id),
          sampleLoading,
          billed: page?.billed.get(id),
          hasDraft,
          serverPreview: page?.serverPreview,
          sourceName: page?.sourceName,
        });
        views.set(id, view);
        if (view.status === "ok" && view.count !== null && !view.frameStale) {
          good.set(id, {
            count: view.count,
            rows: view.rows ?? good.get(id)?.rows ?? null,
            truncated: view.truncated,
          });
        }
      }
      return views;
    },
  };
}
