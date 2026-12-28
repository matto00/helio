// HEL-1632 (design.md D3): which rows the live Output column shows, with which marker and caption. A pure mapping from
// the page's walks and sample state to a render source; every row of the design's table is one branch here.

import type { Frame } from "../../evaluator";
import type { DraftStepView } from "../draftStepView";
import type { NodeSampleState } from "../nodeSample";

export const DRAFT_CAPTION = "Rendered from the draft. Nothing is written until you save and run.";
export const SAVED_PIPELINE_CAPTION = "Rendered from the saved pipeline over the cached sample.";
export const SAMPLE_CAPTION = "Rendered from the cached sample.";
export const LAST_RUN_CAPTION = "Showing the last run.";
export const NOT_PREVIEWED_CAPTION = "Not previewed (AI step): showing the last run's data.";
export const SELECT_STEP_HINT = "Select this step to update it";
/** An upstream error's message is shown by the step editor and the preview table, so the Output only says what it shows. */
export const LAST_GOOD_NOTE = "Showing the last good render.";

/** `none`: nothing to flag; `live`: the current draft's frame; `updating`: a server fallback is in flight; `stale`: a last
 *  good frame or saved rows while a draft exists; `saved`: saved rows with no draft. */
export type LiveMarker = "none" | "live" | "updating" | "stale" | "saved";

export type SampleState = "loading" | "ready" | "unusable";

export type LiveOutputSource =
  | { kind: "loading" }
  | {
      kind: "frame";
      rows: Frame;
      marker: LiveMarker;
      caption: string;
      note: string | null;
      /** The server's `rows` line for this frame was cut at its 1,000-row cap (HEL-1705); a client frame's truncation is
       *  the root sample's, which the caller knows. */
      truncated: boolean;
    }
  | { kind: "saved"; marker: LiveMarker; caption: string; note: string | null };

export interface LiveOutputSourceInput {
  output: { nodeStepId?: string; rootId?: string };
  hasDraft: boolean;
  sample: SampleState;
  /** The saved pipeline's frame for the Output's node (`null` when the walk could not give one). */
  baseFrame: Frame | null;
  /** The sample frame of the Output's root, when it is bound to a root. */
  rootFrame: Frame | null;
  /** The draft's view of the Output's node; for a billed node, the view over the sample with or without a draft. */
  view: DraftStepView | undefined;
  /** HEL-2288: set when the Output's node reads a source billed per read; `note` says why its rows need a run. */
  billed?: { state: NodeSampleState; note: string | null };
}

/** HEL-2288: a billed node without a draft. There is no saved preview to fall back on, so it is the evaluated view or the
 *  last run. */
function billedSavedSource(view: DraftStepView | undefined): LiveOutputSource {
  if (view?.rows != null && view.status !== "notPreviewed") {
    return {
      kind: "frame",
      rows: view.rows,
      marker: "none",
      caption: SAVED_PIPELINE_CAPTION,
      note: null,
      truncated: view.truncated === true,
    };
  }
  if (view?.status === "pending") return { kind: "loading" };
  return saved(false, LAST_RUN_CAPTION, view?.status === "notPreviewed" ? view.message : null);
}

const saved = (
  hasDraft: boolean,
  caption: string,
  note: string | null = null,
  marker: LiveMarker = hasDraft ? "stale" : "saved",
): LiveOutputSource => ({ kind: "saved", marker, caption, note });

export function liveOutputSource(input: LiveOutputSourceInput): LiveOutputSource {
  const { output, hasDraft, sample, baseFrame, rootFrame, view, billed } = input;
  // HEL-2288: a billed node answers from its own sample state, not the roots'.
  if (billed !== undefined) {
    if (billed.state === "loading") return { kind: "loading" };
    if (billed.state !== "ready") return saved(hasDraft, LAST_RUN_CAPTION, billed.note);
  } else {
    if (sample === "loading") return { kind: "loading" };
    if (sample === "unusable") return saved(hasDraft, LAST_RUN_CAPTION);
  }

  if (output.nodeStepId === undefined && output.rootId !== undefined) {
    return rootFrame === null
      ? saved(hasDraft, LAST_RUN_CAPTION)
      : {
          kind: "frame",
          rows: rootFrame,
          marker: "none",
          caption: SAMPLE_CAPTION,
          note: null,
          truncated: false,
        };
  }

  if (!hasDraft) {
    if (billed !== undefined) return billedSavedSource(view);
    return baseFrame === null
      ? saved(false, LAST_RUN_CAPTION)
      : {
          kind: "frame",
          rows: baseFrame,
          marker: "none",
          caption: SAVED_PIPELINE_CAPTION,
          note: null,
          truncated: false,
        };
  }

  if (view === undefined) return saved(true, DRAFT_CAPTION, SELECT_STEP_HINT);
  if (view.status === "notPreviewed") {
    // HEL-2288: "(AI step)" only when that is the reason.
    return view.reason === undefined || view.reason === "ai"
      ? saved(true, NOT_PREVIEWED_CAPTION)
      : saved(true, LAST_RUN_CAPTION, view.message);
  }

  const lastGood = view.rows ?? baseFrame;
  const staleFrame = (note: string | null): LiveOutputSource =>
    lastGood === null
      ? saved(true, DRAFT_CAPTION, note)
      : {
          kind: "frame",
          rows: lastGood,
          marker: "stale",
          caption: DRAFT_CAPTION,
          note,
          truncated: view.truncated === true,
        };

  if (view.status === "ok") {
    if (view.rows === null) return saved(true, DRAFT_CAPTION, SELECT_STEP_HINT);
    if (view.frameStale) return staleFrame(SELECT_STEP_HINT);
    return {
      kind: "frame",
      rows: view.rows,
      marker: "live",
      caption: DRAFT_CAPTION,
      note: null,
      truncated: view.truncated === true,
    };
  }
  if (view.status === "pending") {
    return lastGood === null
      ? saved(true, DRAFT_CAPTION, null, "updating")
      : {
          kind: "frame",
          rows: lastGood,
          marker: "updating",
          caption: DRAFT_CAPTION,
          note: null,
          truncated: view.truncated === true,
        };
  }
  // error | stale: the last good frame; the step's message is not repeated here (LAST_GOOD_NOTE).
  return staleFrame(lastGood === null ? null : LAST_GOOD_NOTE);
}
