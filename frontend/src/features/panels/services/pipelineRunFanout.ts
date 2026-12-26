// HEL-1094 (design.md D1-D3, D6) — a module-scoped, ref-counted fan-out manager for the
// pipeline run-status SSE channel (`GET /api/pipelines/:id/run-events`).
//
// Every panel on a dashboard bound to the same pipeline shares one connection, and a `succeeded`
// run is fanned out to all of them.
//
// `run-events` has no replay, so each `connect()` also compares with `GET .../runs/latest`
// (HEL-1174). HEL-2269: the comparison is made AFTER the stream is accepted, so a run that ended
// before the subscription is in the record and a later one is on the stream. Only when the page
// knows nothing about the pipeline is the record also read first, to have something to compare
// with.

import { apiUrl } from "../../../services/apiUrl";
import { onFreshnessReset } from "../state/outputFreshness";
import { getObservedRunId } from "./pipelineRunMemory";
import {
  clearPendingRun,
  handleLiveRun,
  hasSomethingToCompare,
  reconcile,
  TERMINAL_STATUSES,
  type FanoutEntry,
  type SucceededListener,
} from "./pipelineRunRecord";

export {
  getObservedRunId,
  hasRunBaseline,
  resetRunBaselines,
  seedObservedRun,
} from "./pipelineRunMemory";

const entries = new Map<string, FanoutEntry>();
// A session reset leaves no run waiting to be announced.
onFreshnessReset(() => entries.forEach(clearPendingRun));

function createEntry(pipelineId: string): FanoutEntry {
  return {
    listeners: new Set(),
    terminalListeners: new Set(),
    controller: null,
    retryTimeoutId: null,
    attempt: 0,
    lastObservedRunId: getObservedRunId(pipelineId),
    pending: null,
  };
}

// How long after a terminal event the stream is reopened (HEL-2269 design.md D6).
const REOPEN_DELAY_MS = 500;

/** Bounded exponential backoff for a non-terminal connection failure (design.md D6):
 *  1s, 2s, 4s, ... capped at 30s. `attempt` resets to 0 on the next successful connection. */
export function computeRetryDelayMs(attempt: number): number {
  return Math.min(1000 * 2 ** attempt, 30_000);
}

/**
 * Registers `onSucceeded` to be called every time the given `pipelineId`'s run-status stream
 * reports `succeeded`. The first subscriber for a `pipelineId` opens the single shared SSE
 * connection; the connection is closed when the last subscriber for that `pipelineId`
 * unsubscribes. Returns the unsubscribe function.
 */
export function subscribeToPipelineSucceeded(
  pipelineId: string,
  onSucceeded: SucceededListener,
): () => void {
  let entry = entries.get(pipelineId);
  if (!entry) {
    entry = createEntry(pipelineId);
    entries.set(pipelineId, entry);
    void connect(pipelineId, entry);
  }
  entry.listeners.add(onSucceeded);

  const subscribedEntry = entry;
  let unsubscribed = false;
  return () => {
    if (unsubscribed) return;
    unsubscribed = true;
    subscribedEntry.listeners.delete(onSucceeded);
    if (watcherCount(subscribedEntry) === 0 && entries.get(pipelineId) === subscribedEntry) {
      closeEntry(pipelineId, subscribedEntry);
    }
  };
}

/** HEL-1207 — like `subscribeToPipelineSucceeded` but `onTerminal` fires for a `succeeded` OR
 *  `failed` run (never a dry run). Same shared connection, same first-observation baseline rule. */
export function subscribeToPipelineTerminal(
  pipelineId: string,
  onTerminal: SucceededListener,
): () => void {
  let entry = entries.get(pipelineId);
  if (!entry) {
    entry = createEntry(pipelineId);
    entries.set(pipelineId, entry);
    void connect(pipelineId, entry);
  }
  entry.terminalListeners.add(onTerminal);

  const subscribedEntry = entry;
  let unsubscribed = false;
  return () => {
    if (unsubscribed) return;
    unsubscribed = true;
    subscribedEntry.terminalListeners.delete(onTerminal);
    if (watcherCount(subscribedEntry) === 0 && entries.get(pipelineId) === subscribedEntry) {
      closeEntry(pipelineId, subscribedEntry);
    }
  };
}

function watcherCount(entry: FanoutEntry): number {
  return entry.listeners.size + entry.terminalListeners.size;
}

function closeEntry(pipelineId: string, entry: FanoutEntry): void {
  entries.delete(pipelineId);
  if (entry.retryTimeoutId !== null) {
    clearTimeout(entry.retryTimeoutId);
    entry.retryTimeoutId = null;
  }
  clearPendingRun(entry);
  entry.controller?.abort();
}

function scheduleRetry(pipelineId: string, entry: FanoutEntry): void {
  // Only retry while at least one panel is still watching (design.md D6) — an entry with no
  // listeners has already been (or is being) closed via closeEntry, which aborts in flight.
  if (watcherCount(entry) === 0 || entries.get(pipelineId) !== entry) return;
  const delay = computeRetryDelayMs(entry.attempt);
  entry.attempt += 1;
  scheduleConnect(pipelineId, entry, delay);
}

/** The entry's one scheduled `connect()`; `closeEntry` clears it. */
function scheduleConnect(pipelineId: string, entry: FanoutEntry, delay: number): void {
  entry.retryTimeoutId = setTimeout(() => {
    entry.retryTimeoutId = null;
    void connect(pipelineId, entry);
  }, delay);
}

/** The accepted event stream, or `null` if it could not be opened. */
async function openStream(
  pipelineId: string,
  signal: AbortSignal,
): Promise<ReadableStreamDefaultReader<Uint8Array> | null> {
  try {
    const response = await fetch(apiUrl(`/api/pipelines/${pipelineId}/run-events`), {
      credentials: "include",
      signal,
    });
    const contentType = response.headers.get("Content-Type") ?? "";
    if (!response.ok || !contentType.includes("text/event-stream")) return null;
    return response.body?.getReader() ?? null;
  } catch {
    return null;
  }
}

// The read before the stream, and the one after a refused stream, are awaited: no stream is open
// then. The comparison after the stream is accepted runs BESIDE it (HEL-2269 D3), so a read waiting
// for a connection never holds back events, and it is aborted when its stream ends, so its answer
// can never be applied after a newer event. An abort (the last listener left) returns at once,
// without a retry.
async function connect(pipelineId: string, entry: FanoutEntry): Promise<void> {
  const controller = new AbortController();
  entry.controller = controller;
  const { signal } = controller;

  const readFirst = !hasSomethingToCompare(pipelineId, entry);
  if (readFirst) {
    await reconcile(pipelineId, entry, signal);
    if (signal.aborted) return;
  }

  const reader = await openStream(pipelineId, signal);
  if (signal.aborted) return;
  if (!reader) {
    // One read per failed attempt, so a run is found while the stream stays down.
    if (!readFirst) await reconcile(pipelineId, entry, signal);
    if (signal.aborted) return;
    scheduleRetry(pipelineId, entry);
    return;
  }

  // A validated SSE response is a successful connection — reset the backoff counter
  // (design.md D6) even though the run itself hasn't reached a terminal status yet.
  entry.attempt = 0;

  const comparison = new AbortController();
  signal.addEventListener("abort", () => comparison.abort(), { once: true });
  // Best-effort: whatever goes wrong here must not surface as an unhandled rejection.
  void reconcile(pipelineId, entry, comparison.signal).catch(() => undefined);

  const decoder = new TextDecoder();
  let buffer = "";
  let currentEvent = "";
  let terminalReceived = false;

  try {
    readLoop: while (true) {
      const { done, value } = await reader.read();
      if (done) break;

      buffer += decoder.decode(value, { stream: true });
      const lines = buffer.split("\n");
      buffer = lines.pop() ?? "";

      for (const line of lines) {
        if (line.startsWith("event:")) {
          currentEvent = line.slice("event:".length).trim();
        } else if (line.startsWith("data:")) {
          const data = line.slice("data:".length).trim();
          if (currentEvent === "run-status") {
            try {
              const parsed = JSON.parse(data) as { status?: string; runId?: string };
              if (parsed.status && TERMINAL_STATUSES.has(parsed.status)) {
                terminalReceived = true;
                // An absent `runId` (kept defensive) always announces.
                handleLiveRun(pipelineId, entry, parsed.status, parsed.runId);
                reader.cancel();
                break readLoop;
              }
            } catch {
              // Ignore malformed JSON in the data field.
            }
          }
          currentEvent = "";
        } else if (line === "") {
          currentEvent = "";
        }
      }
    }
  } catch (err) {
    if ((err as Error).name === "AbortError") return;
    scheduleRetry(pipelineId, entry);
    return;
  } finally {
    // The stream is over (a terminal event, a drop or a close): the next connect compares again.
    comparison.abort();
  }

  if (signal.aborted) return;

  if (terminalReceived) {
    // Reconnect after every terminal status (succeeded, failed, or dry_run) so a later write is
    // still caught, as long as a listener remains subscribed. HEL-2269 D6: not at once, so the cards
    // just told request their rows first. Over HTTP/1.1 the new stream would otherwise take the
    // connection the ended one freed. A run that ends meanwhile is found by the comparison. This is
    // not a failure, so the backoff counter is left alone.
    if (watcherCount(entry) > 0) {
      scheduleConnect(pipelineId, entry, REOPEN_DELAY_MS);
    }
  } else {
    // The stream ended without ever reporting a terminal status — a connection failure per
    // design.md D6, not a normal reconnect.
    scheduleRetry(pipelineId, entry);
  }
}
