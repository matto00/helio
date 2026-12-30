// What the page holds for one watched pipeline, shared by the fan-out, the run rules and the announce gate.

export type SucceededListener = () => void;

/** HEL-2276 D9: a finished run waiting to be announced. */
export interface WaitingRun {
  runId: string | undefined;
  status: "succeeded" | "failed";
  by: "record" | "event";
  /** False for a run that a newer one has overtaken as the baseline. */
  observe: boolean;
}

export interface FanoutEntry {
  listeners: Set<SucceededListener>;
  /** HEL-1207 — notified on EVERY non-dry terminal outcome (succeeded or failed), for consumers
   *  (the provenance cache) whose content changes on a failed run too. Refcounted together with `listeners`. */
  terminalListeners: Set<SucceededListener>;
  // HEL-1174: the most recent terminal run id this entry has adopted or told its listeners about.
  lastObservedRunId: string | undefined;
  /** HEL-2269: a succeeded run found in the record, waiting for its event. */
  pending: { runId: string; timer: ReturnType<typeof setTimeout> } | null;
  waiting: WaitingRun[];
  /** HEL-2276 D8: when the page began to watch this pipeline, for the first sight of it. */
  watchedSince: number;
}
