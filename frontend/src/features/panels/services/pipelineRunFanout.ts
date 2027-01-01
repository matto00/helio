// HEL-1094 — a module-scoped, ref-counted fan-out of finished pipeline runs: every panel on a dashboard bound to a
// pipeline is told when one of its runs ends.
//
// HEL-2276: one stream carries every watched pipeline (`runEventStream.ts`). It begins with each pipeline's latest
// finished runs, so a run that ended while nothing was subscribed is found there (the rules are in
// `pipelineRunRecord.ts`); what is new is announced in joined refreshes (`runAnnounceGate.ts`). While the stream cannot
// be had, `runs/latest` is read instead, one pipeline a second.

import { reportRunFinished } from "../../../services/runFinished";
import { cancelRunReads, type RunRead } from "../../../services/runReadBatch";
import { registerSessionReset } from "../../../shared/session/sessionReset";
import { onFreshnessReset, pipelineIdOfOutput } from "../state/outputFreshness";
import { getObservedRunId } from "./pipelineRunMemory";
import {
  applySnapshot,
  clearPendingRun,
  handleLiveRun,
  reconcile,
  TERMINAL_STATUSES,
  type FanoutEntry,
  type SucceededListener,
} from "./pipelineRunRecord";
import { dropWaiting } from "./runAnnounceGate";
import { createRunEventStream } from "./runEventStream";

export {
  getObservedRunId,
  hasRunBaseline,
  resetRunBaselines,
  seedObservedRun,
} from "./pipelineRunMemory";
export { computeRetryDelayMs } from "./runEventStream";

/** How long a pipeline is unwatched before its joined reads are cancelled (the stream's settling wait). */
const UNWATCHED_MS = 150;
const FALLBACK_STEP_MS = 1_000;
const FALLBACK_EVERY_MS = 30_000;

const entries = new Map<string, FanoutEntry>();

let fallbackTimer: ReturnType<typeof setTimeout> | null = null;
let fallbackAbort = new AbortController();
const readAt = new Map<string, number>();

/** One read: the watched pipeline not read for longest, if it is due. */
function readNext(): void {
  const now = Date.now();
  let next: [string, FanoutEntry] | null = null;
  let oldest = now - FALLBACK_EVERY_MS;
  for (const [pipelineId, entry] of entries) {
    const at = readAt.get(pipelineId) ?? Number.NEGATIVE_INFINITY;
    // The first of the longest unread, so they are read in the order they were watched.
    if (next === null ? at <= oldest : at < oldest) {
      next = [pipelineId, entry];
      oldest = at;
    }
  }
  if (next === null) return;
  readAt.set(next[0], now);
  // Best-effort: whatever goes wrong here must not surface as an unhandled rejection.
  void reconcile(next[0], next[1], fallbackAbort.signal).catch(() => undefined);
}

function stopFallback(): void {
  if (fallbackTimer !== null) clearTimeout(fallbackTimer);
  fallbackTimer = null;
  fallbackAbort.abort();
  fallbackAbort = new AbortController();
}

function setFallback(on: boolean): void {
  if (!on) return stopFallback();
  if (fallbackTimer !== null) return;
  const step = () => {
    readNext();
    fallbackTimer = setTimeout(step, FALLBACK_STEP_MS);
  };
  step();
}

const stream = createRunEventStream({
  latestRuns: (pipelineId, runs) => {
    const entry = entries.get(pipelineId);
    if (entry) applySnapshot(pipelineId, entry, runs);
  },
  runStatus: (pipelineId, status, runId) => {
    if (TERMINAL_STATUSES.has(status)) reportRunFinished();
    const entry = entries.get(pipelineId);
    if (entry) handleLiveRun(pipelineId, entry, status, runId);
    else stream.forgetOpened();
  },
  unavailable: setFallback,
});

/** Sign-out (and tests): the stream was opened for the user who is leaving. */
function resetForSessionEnd(): void {
  stream.reset();
  stopFallback();
  readAt.clear();
  entries.forEach((entry) => {
    clearPendingRun(entry);
    dropWaiting(entry);
  });
  // Cards that stay mounted are watched again once the settling wait passes.
  if (entries.size > 0) stream.watch(entries.keys());
}
onFreshnessReset(resetForSessionEnd);
registerSessionReset("pipelineRunFanout", {
  covers: [
    // The stream's own state is inside it; `resetForSessionEnd` closes it.
    "features/panels/services/pipelineRunFanout.ts#stream",
    "features/panels/services/pipelineRunFanout.ts#readAt",
    "features/panels/services/pipelineRunFanout.ts#fallbackTimer",
    "features/panels/services/pipelineRunFanout.ts#fallbackAbort",
  ],
  // The freshness reset above runs the rest; this one is for a sign-out, which may run it first or second.
  reset: () => {
    stopFallback();
    readAt.clear();
  },
});

function createEntry(pipelineId: string): FanoutEntry {
  return {
    listeners: new Set(),
    terminalListeners: new Set(),
    lastObservedRunId: getObservedRunId(pipelineId),
    pending: null,
    waiting: [],
    watchedSince: Date.now(),
  };
}

function watcherCount(entry: FanoutEntry): number {
  return entry.listeners.size + entry.terminalListeners.size;
}

function pipelineOf(read: RunRead): string | undefined {
  return read.kind === "pipeline" ? read.pipelineId : pipelineIdOfOutput(read.outputId);
}

function closeEntry(pipelineId: string, entry: FanoutEntry): void {
  entries.delete(pipelineId);
  readAt.delete(pipelineId);
  // A run not yet told is dropped with the entry. A return before the stream settles keeps the same set, so ask for a
  // new stream anyway: its snapshot names the run again.
  if (entry.pending !== null || entry.waiting.length > 0) stream.forgetOpened();
  clearPendingRun(entry);
  dropWaiting(entry);
  stream.watch(entries.keys());
  if (entries.size === 0) stopFallback();
  setTimeout(() => {
    if (!entries.has(pipelineId)) cancelRunReads((read) => pipelineOf(read) === pipelineId);
  }, UNWATCHED_MS);
}

function subscribe(
  pipelineId: string,
  listener: SucceededListener,
  kind: "listeners" | "terminalListeners",
): () => void {
  let entry = entries.get(pipelineId);
  if (!entry) {
    entry = createEntry(pipelineId);
    entries.set(pipelineId, entry);
    stream.watch(entries.keys());
  }
  entry[kind].add(listener);

  const subscribedEntry = entry;
  let unsubscribed = false;
  return () => {
    if (unsubscribed) return;
    unsubscribed = true;
    subscribedEntry[kind].delete(listener);
    if (watcherCount(subscribedEntry) === 0 && entries.get(pipelineId) === subscribedEntry) {
      closeEntry(pipelineId, subscribedEntry);
    }
  };
}

/** Registers `onSucceeded` to be called when a run of `pipelineId` succeeds. Returns the unsubscribe function. */
export function subscribeToPipelineSucceeded(
  pipelineId: string,
  onSucceeded: SucceededListener,
): () => void {
  return subscribe(pipelineId, onSucceeded, "listeners");
}

/** HEL-1207 — like `subscribeToPipelineSucceeded` but `onTerminal` fires for a `succeeded` OR
 *  `failed` run (never a dry run). */
export function subscribeToPipelineTerminal(
  pipelineId: string,
  onTerminal: SucceededListener,
): () => void {
  return subscribe(pipelineId, onTerminal, "terminalListeners");
}
