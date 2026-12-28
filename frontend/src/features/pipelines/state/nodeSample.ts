// HEL-2288 (design.md D5): where the sample of a billed node stands, over every source the node reads (joined ones too).

import type { SampleAccess } from "../../sources/hooks/useSourceSampleAccess";
import type { SourceSampleEntry } from "../../sources/state/sourceSamplesSlice";
import { sourcesOfReads, type NodeReads } from "./billedNodes";

export type NodeSampleState =
  | "noSample"
  | "tooLargeJoin"
  | "failed"
  | "loading"
  | "waiting"
  | "ready";

export interface SourceSampleInfo {
  billed: boolean;
  entry: SourceSampleEntry | undefined;
  access: SampleAccess;
  /** A source kind that has no rows to sample. */
  image: boolean;
}

export interface NodeSample {
  state: NodeSampleState;
  reads: NodeReads;
  /** The sources a press would read; empty while the node is not waiting on the user. */
  offer: readonly string[];
  /** Every offered source may be sampled by this caller. */
  canLoad: boolean;
  /** A billed source is joined into the node's rows. */
  billedJoin: boolean;
  /** The node is, or comes after, an AI step: its own rows exist only after a run. */
  ai: boolean;
  /** `tooLargeJoin`: the joined source whose sample is cut. */
  tooLargeSourceId: string | null;
}

export function nodeSampleOf(
  reads: NodeReads,
  info: (sourceId: string) => SourceSampleInfo,
  ai: boolean,
): NodeSample {
  const all = sourcesOfReads(reads);
  const missing = all.filter((id) => info(id).entry?.sample === undefined);
  const base: NodeSample = {
    state: "ready",
    reads,
    offer: [],
    canLoad: false,
    billedJoin: reads.joinedSourceIds.some((id) => info(id).billed),
    ai,
    tooLargeSourceId: null,
  };

  // A billed source the caller may not sample keeps the node `waiting` (a viewer is told who can load it); any other
  // source that can never be sampled here means these rows wait for a run.
  const blocked = (id: string) => {
    const s = info(id);
    return s.image || (!s.billed && (s.access === "no" || s.access === "unavailable"));
  };
  const billedDenied = missing.some((id) => {
    const s = info(id);
    return s.billed && (s.access === "no" || s.access === "unavailable");
  });
  if (!billedDenied && missing.some(blocked)) return { ...base, state: "noSample" };

  const tooLarge = reads.joinedSourceIds.find((id) => info(id).entry?.sample?.truncated === true);
  if (tooLarge !== undefined) return { ...base, state: "tooLargeJoin", tooLargeSourceId: tooLarge };
  if (missing.length === 0) return base;
  if (billedDenied) return { ...base, state: "waiting", offer: missing };

  // Free sources are read by themselves and first: nothing is offered, and nothing is called failed, until they have
  // answered. A read the user pressed for (it has an `announcer`) is not one of these: its button stays.
  const settling = missing.some((id) => {
    const s = info(id);
    const pressed = s.entry?.announcer !== undefined;
    return s.access === "unknown" || (!s.billed && s.entry?.status !== "error" && !pressed);
  });
  const state: NodeSampleState = settling
    ? "loading"
    : missing.some((id) => info(id).entry?.status === "error")
      ? "failed"
      : missing.some((id) => info(id).entry?.status === "loading")
        ? "loading"
        : "waiting";
  return {
    ...base,
    state,
    offer: settling ? [] : missing,
    canLoad: !settling && missing.every((id) => info(id).access === "yes"),
  };
}
