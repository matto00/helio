// What a finished run means to the page: from a live event, from the stream's first `latest-runs` snapshot, or from
// `runs/latest` while there is no stream. A run not yet known is queued to be announced (`runAnnounceGate.ts`).

import { apiUrl } from "../../../services/apiUrl";
import type { FanoutEntry } from "./pipelineRunEntry";
import {
  announcedBy,
  isRunKnown,
  markAnnounced,
  markRunsAnswered,
  rememberObservedRun,
  wereRunsAnswered,
} from "./pipelineRunMemory";
import { queueAnnouncement } from "./runAnnounceGate";
import type { SnapshotRun } from "./runEventStream";

export type { FanoutEntry, SucceededListener } from "./pipelineRunEntry";

export const TERMINAL_STATUSES = new Set(["succeeded", "failed", "dry_run"]);

// The record can say `succeeded` while the run's rows are still being stored; the event follows once they are.
const EVENT_WAIT_MS = 2_000;
// HEL-2276 D8: `completed_at` is taken when a run STARTS storing its rows, and the stream settles before it opens.
const FIRST_SIGHT_MARGIN_MS = 3_000;
// Without a stream no event follows for a run whose rows were still being stored, so a first read looks further back.
const UNSTREAMED_FIRST_SIGHT_MARGIN_MS = 30_000;

export function hasSomethingToCompare(pipelineId: string, entry: FanoutEntry): boolean {
  return entry.lastObservedRunId !== undefined || wereRunsAnswered(pipelineId);
}

function recordObservedRun(
  pipelineId: string,
  entry: FanoutEntry,
  runId: string,
  status: string,
): void {
  entry.lastObservedRunId = runId;
  rememberObservedRun(pipelineId, runId, status);
}

export function clearPendingRun(entry: FanoutEntry): void {
  if (entry.pending === null) return;
  clearTimeout(entry.pending.timer);
  entry.pending = null;
}

function isWaiting(entry: FanoutEntry, runId: string): boolean {
  return entry.waiting.some((w) => w.runId === runId);
}

/** A dry run tells nobody: it is only recorded. */
function tell(
  pipelineId: string,
  entry: FanoutEntry,
  status: string,
  runId: string | undefined,
  by: "record" | "event",
  observe = true,
): void {
  if (status === "succeeded" || status === "failed") {
    queueAnnouncement(pipelineId, entry, { runId, status, by, observe });
  } else if (runId !== undefined) {
    markAnnounced(pipelineId, runId, status, by);
    if (observe) recordObservedRun(pipelineId, entry, runId, status);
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
    tell(pipelineId, entry, status, runId, "event", observe);
  } else if (runId !== undefined) {
    recordObservedRun(pipelineId, entry, runId, status);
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
    tell(pipelineId, entry, "succeeded", runId, "record", unmoved);
  }, EVENT_WAIT_MS);
  entry.pending = { runId, timer };
}

/** One run found in a record. `news` is whether a run the page does not know is to be announced. */
function applyRecordedRun(
  pipelineId: string,
  entry: FanoutEntry,
  status: string,
  runId: string,
  news: boolean,
): void {
  if (entry.pending?.runId === runId || isWaiting(entry, runId)) return;
  // HEL-1094: a plain page load tells nobody. A known run is only adopted (two runs can end close together).
  if (!news || isRunKnown(runId)) {
    recordObservedRun(pipelineId, entry, runId, status);
  } else if (status === "succeeded") {
    waitForEvent(pipelineId, entry, runId);
  } else {
    // Not known until it is announced: while it waits, `isWaiting` keeps it from being queued twice, and a run dropped
    // with its entry must be news to the next snapshot.
    tell(pipelineId, entry, status, runId, "record");
  }
}

/** HEL-2276 D3/D8: the newest succeeded and newest finished run, which the stream opens with and `runs/latest` names.
 *  On a pipeline the page knows, any run it does not know is news, whatever else it knows; on first sight, only a run
 *  that ended since the watching began, or at most the margin before. */
export function applySnapshot(
  pipelineId: string,
  entry: FanoutEntry,
  runs: SnapshotRun[],
  firstSightMargin = FIRST_SIGHT_MARGIN_MS,
): void {
  const firstSight = !hasSomethingToCompare(pipelineId, entry);
  markRunsAnswered(pipelineId);
  const watchedFor = Date.now() - entry.watchedSince;
  // Older first, so the newest finished run ends up as the baseline.
  for (const run of [...runs].sort((a, b) => b.ageMs - a.ageMs)) {
    if (!TERMINAL_STATUSES.has(run.status)) continue;
    const news = !firstSight || run.ageMs < watchedFor + firstSightMargin;
    applyRecordedRun(pipelineId, entry, run.status, run.runId, news);
  }
}

interface LatestRunSummary {
  id?: string;
  status?: string;
  /** Absent from an older server, whose answer names the newest run only. */
  finishedRuns?: SnapshotRun[];
}

/** What a read's finished runs mean: the stream's own rules, and one repeat. A run is recorded as succeeded before its
 *  rows are stored, and only the stream's event says when they are. So a success this page told from a record is told
 *  once more, as if that event had come, when a read still names it as the newest one. */
function applyReadRuns(pipelineId: string, entry: FanoutEntry, runs: SnapshotRun[]): void {
  applySnapshot(pipelineId, entry, runs, UNSTREAMED_FIRST_SIGHT_MARGIN_MS);
  const succeeded = runs.find((r) => r.status === "succeeded");
  if (succeeded && announcedBy(succeeded.runId) === "record") {
    handleLiveRun(pipelineId, entry, "succeeded", succeeded.runId);
  }
}

/** Reads the latest persisted runs, for a page without the stream. With nothing to compare them with, a run that ended
 *  well before the watching is adopted silently: the cards' own first fetch covers it. Best-effort: a failed read
 *  changes nothing. */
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
  if (Array.isArray(data.finishedRuns)) return applyReadRuns(pipelineId, entry, data.finishedRuns);
  markRunsAnswered(pipelineId);

  // HEL-1174: a queued or running run is never adopted, or its own terminal event would be dropped.
  if (data.id === entry.lastObservedRunId || !TERMINAL_STATUSES.has(data.status)) return;
  // A first look made long after the cards' first read (three streams failed before it) cannot tell whether they have
  // this run's rows: telling them costs one refresh at most, staying silent could leave them old for good.
  const late = Date.now() - entry.watchedSince > FIRST_SIGHT_MARGIN_MS;
  applyRecordedRun(pipelineId, entry, data.status, data.id, comparable || late);
}
