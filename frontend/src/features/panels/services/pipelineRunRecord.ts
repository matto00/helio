// Telling a pipeline's listeners about a run, and finding runs in the persisted record (`runs/latest`).
// HEL-1174: `run-events` has no replay, so a run that ends while no stream is subscribed is only in the record.

import { apiUrl } from "../../../services/apiUrl";
import { invalidatePipeline } from "../state/outputFreshness";
import {
  announcedBy,
  markAnnounced,
  markRunsAnswered,
  rememberObservedRun,
  wereRunsAnswered,
} from "./pipelineRunMemory";

export type SucceededListener = () => void;

export interface FanoutEntry {
  listeners: Set<SucceededListener>;
  /** HEL-1207 — notified on EVERY non-dry terminal outcome (succeeded or failed), for consumers
   *  (the provenance cache) whose content changes on a failed run too. Shares this entry's single
   *  SSE connection; refcounted together with `listeners`. */
  terminalListeners: Set<SucceededListener>;
  controller: AbortController | null;
  retryTimeoutId: ReturnType<typeof setTimeout> | null;
  attempt: number;
  // HEL-1174: the most recent terminal run id this entry has adopted or told its listeners about.
  lastObservedRunId: string | undefined;
  /** HEL-2269: a succeeded run found in the record, waiting for its event. */
  pending: { runId: string; timer: ReturnType<typeof setTimeout> } | null;
}

export const TERMINAL_STATUSES = new Set(["succeeded", "failed", "dry_run"]);

// The record can say `succeeded` while the run's rows are still being stored; the event follows once they are.
const EVENT_WAIT_MS = 2_000;

export function hasSomethingToCompare(pipelineId: string, entry: FanoutEntry): boolean {
  return entry.lastObservedRunId !== undefined || wereRunsAnswered(pipelineId);
}

function recordObservedRun(pipelineId: string, entry: FanoutEntry, runId: string): void {
  entry.lastObservedRunId = runId;
  rememberObservedRun(pipelineId, runId);
}

export function clearPendingRun(entry: FanoutEntry): void {
  if (entry.pending === null) return;
  clearTimeout(entry.pending.timer);
  entry.pending = null;
}

/** Tells the listeners about a terminal run (a dry run tells nobody) and records it. `observe` is false for a run
 *  that a newer one has overtaken as the baseline. */
function announce(
  pipelineId: string,
  entry: FanoutEntry,
  status: string,
  runId: string | undefined,
  by: "record" | "event",
  observe = true,
): void {
  if (status === "succeeded") {
    invalidatePipeline(pipelineId);
    for (const listener of entry.listeners) listener();
  }
  if (status === "succeeded" || status === "failed") {
    for (const listener of entry.terminalListeners) listener();
  }
  if (runId !== undefined) {
    markAnnounced(runId, by);
    if (observe) recordObservedRun(pipelineId, entry, runId);
  }
}

/** A terminal event from the stream. A run already told is dropped, except a succeeded one that was told from the
 *  record: its event shows that the rows may still have been being stored then. */
export function handleLiveRun(
  pipelineId: string,
  entry: FanoutEntry,
  status: string,
  runId: string | undefined,
): void {
  const told = runId === undefined ? undefined : announcedBy(runId);
  if (told === undefined || (told === "record" && status === "succeeded")) {
    // The cards are about to read rows that supersede a pending run's.
    if (status === "succeeded") clearPendingRun(entry);
    // A second telling must not move the baseline back from a newer run recorded since the first.
    const observe = told === undefined || entry.lastObservedRunId === runId;
    announce(pipelineId, entry, status, runId, "event", observe);
  } else if (runId !== undefined) {
    recordObservedRun(pipelineId, entry, runId);
  }
}

function waitForEvent(pipelineId: string, entry: FanoutEntry, runId: string): void {
  // The same run found again (a reconnect) keeps its first deadline.
  if (entry.pending?.runId === runId) return;
  clearPendingRun(entry);
  const baseline = entry.lastObservedRunId;
  const timer = setTimeout(() => {
    entry.pending = null;
    // A baseline that moved during the wait names a newer run: it must not move back.
    const unmoved = entry.lastObservedRunId === baseline;
    announce(pipelineId, entry, "succeeded", runId, "record", unmoved);
  }, EVENT_WAIT_MS);
  entry.pending = { runId, timer };
}

interface LatestRunSummary {
  id?: string;
  status?: string;
}

/** Reads the latest persisted run. With nothing to compare it with, a terminal run is adopted silently: the cards'
 *  own first fetch covers it. Otherwise a new one is announced. Best-effort: a failed read changes nothing. */
export async function reconcile(
  pipelineId: string,
  entry: FanoutEntry,
  signal: AbortSignal,
): Promise<void> {
  let response: Response;
  let data: LatestRunSummary | null = null;
  try {
    response = await fetch(apiUrl(`/api/pipelines/${pipelineId}/runs/latest`), {
      credentials: "include",
      signal,
    });
    if (response.ok) data = (await response.json()) as LatestRunSummary | null;
  } catch {
    return;
  }
  if (signal.aborted) return;

  const comparable = hasSomethingToCompare(pipelineId, entry);
  // 404 means "no runs yet" (or no access); any other failure or a malformed body is not an answer.
  if (response.status === 404) markRunsAnswered(pipelineId);
  if (!data?.id || !data.status) return;
  markRunsAnswered(pipelineId);

  // HEL-1174: a queued or running run is never adopted, or its own terminal event would be dropped.
  if (data.id === entry.lastObservedRunId || !TERMINAL_STATUSES.has(data.status)) return;

  // HEL-1094: a plain page load tells nobody. An announced run is only adopted (two runs can end close together).
  if (!comparable || announcedBy(data.id) !== undefined) {
    recordObservedRun(pipelineId, entry, data.id);
  } else if (data.status === "succeeded") {
    waitForEvent(pipelineId, entry, data.id);
  } else {
    announce(pipelineId, entry, data.status, data.id, "record");
  }
}
