// HEL-2276 D9 -- joined announcements. Runs to be announced wait in their entries; one gate for the page tells all that
// waits. It opens at once when the last refresh started 2 s or more ago and its joint reads are answered (or have been
// under way for 10 s); while a refused batch waits it stays shut, however long. Every waiting pipeline is invalidated
// before any listener is told, and the reads the listeners start join one batch.

import { registerSessionReset } from "../../../shared/session/sessionReset";
import { onRunReadsIdle, openRunReadWindow, runReadsState } from "../../../services/runReadBatch";
import { onFreshnessReset } from "../state/outputFreshness";
import { invalidateForRun } from "../state/outputMetaCache";
import { markAnnounced, rememberObservedRun } from "./pipelineRunMemory";
import type { FanoutEntry, WaitingRun } from "./pipelineRunEntry";

const GAP_MS = 2_000;
const LONGEST_REFRESH_MS = 10_000;

const queued = new Map<FanoutEntry, string>();
let lastStart = Number.NEGATIVE_INFINITY;
let timer: ReturnType<typeof setTimeout> | null = null;
let scheduled = false;

export function queueAnnouncement(pipelineId: string, entry: FanoutEntry, run: WaitingRun): void {
  const same = run.runId === undefined ? -1 : entry.waiting.findIndex((w) => w.runId === run.runId);
  // An event for a run that waits from the record: it is told once, as the event's.
  if (same >= 0) entry.waiting[same] = run.by === "event" ? run : entry.waiting[same];
  else entry.waiting.push(run);
  queued.set(entry, pipelineId);
  schedule();
}

/** An entry that is closed, or a session that ends, drops what waits: it counts as not told. */
export function dropWaiting(entry: FanoutEntry): void {
  entry.waiting = [];
  queued.delete(entry);
}

// After the whole chunk or snapshot has been read, so runs that arrived together are announced together.
function schedule(): void {
  if (scheduled) return;
  scheduled = true;
  void Promise.resolve().then(() => {
    scheduled = false;
    flush();
  });
}

/** `0` when the gate is open, else how long until it may be (`Infinity`: until the joint reads say so). */
function waitFor(now: number): number {
  const reads = runReadsState();
  if (reads.waiting) return Number.POSITIVE_INFINITY;
  const sinceLast = now - lastStart;
  // A clock that went back (a test's) does not shut the gate.
  if (sinceLast >= 0 && sinceLast < GAP_MS) return GAP_MS - sinceLast;
  if (!reads.idle && now - reads.since < LONGEST_REFRESH_MS) {
    return Number.isFinite(reads.since) ? reads.since + LONGEST_REFRESH_MS - now : GAP_MS;
  }
  return 0;
}

function flush(): void {
  if (timer !== null) clearTimeout(timer);
  timer = null;
  if (queued.size === 0) return;
  const now = Date.now();
  const wait = waitFor(now);
  if (wait > 0) {
    if (Number.isFinite(wait)) timer = setTimeout(flush, wait);
    return;
  }
  lastStart = now;
  announce();
}

function announce(): void {
  const told = [...queued].map(([entry, pipelineId]) => {
    const runs = entry.waiting;
    entry.waiting = [];
    return { entry, pipelineId, runs };
  });
  queued.clear();
  openRunReadWindow();
  // All first: a read that any invalidation overtakes is dropped, so no listener may start one before the last.
  invalidateForRun(
    told.filter((t) => t.runs.some((r) => r.status === "succeeded")).map((t) => t.pipelineId),
  );
  for (const { entry, pipelineId, runs } of told) {
    if (runs.some((r) => r.status === "succeeded")) {
      for (const listener of entry.listeners) listener();
    }
    for (const listener of entry.terminalListeners) listener();
    for (const run of runs) {
      if (run.runId === undefined) continue;
      markAnnounced(pipelineId, run.runId, run.status, run.by);
      if (run.observe) {
        entry.lastObservedRunId = run.runId;
        rememberObservedRun(pipelineId, run.runId, run.status);
      }
    }
  }
}

onRunReadsIdle(() => {
  if (queued.size > 0) schedule();
});
onFreshnessReset(() => resetRunAnnouncements());

/** Sign-out (and tests): nothing waits and the gate is open. */
export function resetRunAnnouncements(): void {
  if (timer !== null) clearTimeout(timer);
  timer = null;
  for (const entry of queued.keys()) entry.waiting = [];
  queued.clear();
  lastStart = Number.NEGATIVE_INFINITY;
}

registerSessionReset("runAnnounceGate", {
  covers: [
    "features/panels/services/runAnnounceGate.ts#queued",
    "features/panels/services/runAnnounceGate.ts#lastStart",
    "features/panels/services/runAnnounceGate.ts#timer",
    "features/panels/services/runAnnounceGate.ts#scheduled",
  ],
  reset: resetRunAnnouncements,
});
