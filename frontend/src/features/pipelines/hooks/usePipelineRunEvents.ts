import { useEffect, useRef, useState } from "react";

import { apiUrl } from "../../../services/apiUrl";
import { reportRunFinished } from "../../../services/runFinished";
import { computeRetryDelayMs } from "../../panels/services/pipelineRunFanout";
import { fetchRunRecord } from "../services/pipelineRunRecordService";
import { readRunStatusEvents } from "./runEventsSseReader";

// HEL-905 (design.md Decision 6): "node-progress" is a NEW, non-terminal status -- deliberately
// NOT in TERMINAL_STATUSES below, so the stream stays open across it.
export type SseRunStatus =
  | "queued"
  | "running"
  | "succeeded"
  | "failed"
  | "dry_run"
  | "node-progress";

export interface RunStatusEventData {
  status: SseRunStatus;
  rowCount?: number;
  errorLog?: string;
  /** HEL-905: present only on a "node-progress" event -- the completed node's step id
   *  (absent/undefined for the pipeline root). */
  nodeId?: string;
  /** HEL-1174 (design.md Decision 3): the run this event belongs to. HEL-1643: this hook reads it to pick the
   *  watched run (the newest one seen), which a reconnect reconciles against that run's record and which
   *  de-duplicates `onTerminal` to once per run. */
  runId?: string;
}

export interface RunEventsState {
  status: SseRunStatus | null;
  rowCount: number | null;
  errorLog: string | null;
  /** Set when the SSE connection cannot be established or drops mid-run. */
  connectionError: string | null;
  /** HEL-1643: true while the stream is down (dropped, or permanently refused) and the displayed status may be out
   *  of date. Cleared when a reconnect yields a valid event stream. */
  stale: boolean;
  /** HEL-905 (design.md Decision 6): the most recent "node-progress" event's node id, or the
   *  pipeline root (`null`). Populated ONLY by a "node-progress" event -- never overwrites
   *  `status`/`rowCount`, so `PipelineDetailFooter`'s existing five-branch render and
   *  `PipelineDetailPage`'s row-count display are unaffected by this field's presence. */
  nodeId: string | null;
  /** HEL-905: the most recent "node-progress" event's row count for that node. */
  nodeRowCount: number | null;
}

export interface UsePipelineRunEventsOptions {
  pipelineId: string | undefined;
  active: boolean;
  onTerminal?: (event: RunStatusEventData) => void;
}

const TERMINAL_STATUSES = new Set<SseRunStatus>(["succeeded", "failed", "dry_run"]);

const INITIAL_STATE: RunEventsState = {
  status: null,
  rowCount: null,
  errorLog: null,
  connectionError: null,
  stale: false,
  nodeId: null,
  nodeRowCount: null,
};

/**
 * Opens an authenticated SSE connection to GET /api/pipelines/:id/run-events
 * while active is true. Uses fetch + ReadableStream (rather than EventSource,
 * which can't send `credentials: "include"`) so the `helio_session` cookie
 * (HEL-287 CodeQL #8) attaches automatically.
 *
 * - Connection is opened when active is true and pipelineId is defined.
 * - Auto-closes when a terminal status (succeeded, failed, dry_run) is received.
 * - Closes (via AbortController) when active flips to false.
 * - onTerminal is called with the terminal event data before closing, at most once per watched run.
 * - HEL-1643: a stream that ends or errors before a terminal event, a failed fetch and a non-SSE response are a
 *   DROP: `stale` and `connectionError` are set, the last status is kept, and the connection is retried with the
 *   fanout's bounded backoff (1 s doubling, capped 30 s). A 401/403/404 is permanent (stale, no retry).
 * - HEL-1643: on a RECONNECT, once the new stream is validated (so a terminal published from then on arrives on
 *   it), the watched run's record is read; a terminal record is applied exactly like a live terminal event, so a
 *   run that finished while disconnected is not missed and nothing falls between record and stream.
 * - Activation resets every field, so a new run never shows the previous run's state.
 */
export function usePipelineRunEvents({
  pipelineId,
  active,
  onTerminal,
}: UsePipelineRunEventsOptions): RunEventsState {
  const [state, setState] = useState<RunEventsState>(INITIAL_STATE);

  // Stable ref so the event handler always sees the latest onTerminal callback
  // without needing to recreate the fetch connection.
  const onTerminalRef = useRef(onTerminal);
  useEffect(() => {
    onTerminalRef.current = onTerminal;
  });

  useEffect(() => {
    if (!active || !pipelineId) {
      return;
    }

    // Activation starts a fresh watch: a new run must never show the previous run's status or `stale` flag. The reset
    // belongs to this activation (not to a deactivation, which must keep the final status on screen).
    // eslint-disable-next-line react-hooks/set-state-in-effect
    setState(INITIAL_STATE);

    let unmounted = false;
    let attempt = 0;
    let everConnected = false;
    let retryTimer: ReturnType<typeof setTimeout> | undefined;
    let connection: AbortController | undefined;
    // The newest run id seen on an event; reconciled against its record after a reconnect.
    let watchedRunId: string | null = null;
    let terminalFiredForRun: string | null = null;

    // Applies a run-level event exactly like a live one and fires onTerminal once per run. Returns true when
    // the event is terminal (the caller closes the stream).
    function applyRunLevel(parsed: RunStatusEventData): boolean {
      setState((prev) => ({
        ...prev,
        status: parsed.status,
        rowCount: parsed.rowCount ?? null,
        errorLog: parsed.errorLog ?? null,
        connectionError: null,
        // HEL-905 (evaluation-1.md non-blocking suggestion): a fresh run-level
        // event (queued/running) resets the per-node fields so a PRIOR run's
        // nodeId/nodeRowCount cannot leak into the new run before its own first
        // "node-progress" event arrives.
        ...(parsed.status === "queued" || parsed.status === "running"
          ? { nodeId: null, nodeRowCount: null }
          : {}),
      }));
      if (!TERMINAL_STATUSES.has(parsed.status)) return false;
      const runKey = parsed.runId ?? watchedRunId ?? "";
      if (terminalFiredForRun !== runKey) {
        terminalFiredForRun = runKey;
        reportRunFinished();
        onTerminalRef.current?.(parsed);
      }
      return true;
    }

    // Returns true when the stream should be closed (a terminal event, live or applied).
    function handleEvent(parsed: RunStatusEventData): boolean {
      if (unmounted) return true;
      if (parsed.runId) watchedRunId = parsed.runId;
      // HEL-905 (design.md Decision 6): a "node-progress" event updates ONLY the
      // new per-node fields -- it must never overwrite `status`/`rowCount`, the
      // run-level fields the footer/preview-modal already read.
      if (parsed.status === "node-progress") {
        setState((prev) => ({
          ...prev,
          nodeId: parsed.nodeId ?? null,
          nodeRowCount: parsed.rowCount ?? null,
        }));
        return false;
      }
      return applyRunLevel(parsed);
    }

    function drop(message: string) {
      if (unmounted) return;
      setState((prev) => ({ ...prev, stale: true, connectionError: message }));
      retryTimer = setTimeout(() => void connect(), computeRetryDelayMs(attempt));
      attempt += 1;
    }

    async function reconcile(runId: string, conn: AbortController) {
      let record;
      try {
        record = await fetchRunRecord(pipelineId as string, runId);
      } catch {
        // 404 / network error: nothing to reconcile; the open stream carries any later terminal.
        return;
      }
      if (unmounted || conn.signal.aborted || watchedRunId !== runId) return;
      if (TERMINAL_STATUSES.has(record.status)) {
        const closes = applyRunLevel({
          status: record.status,
          rowCount: record.rowCount ?? undefined,
          errorLog: record.errorLog ?? undefined,
          runId,
        });
        if (closes) conn.abort();
      }
    }

    async function connect() {
      const conn = new AbortController();
      connection = conn;

      let response: Response;
      try {
        response = await fetch(apiUrl(`/api/pipelines/${pipelineId}/run-events`), {
          credentials: "include",
          signal: conn.signal,
        });
      } catch (err) {
        if ((err as Error).name === "AbortError") return;
        drop("Connection failed");
        return;
      }

      // A refusal that retrying cannot fix: the pipeline is gone or access was revoked (HEL-1643).
      if ([401, 403, 404].includes(response.status)) {
        if (!unmounted) {
          setState((prev) => ({
            ...prev,
            stale: true,
            connectionError: `Unexpected response: ${response.status}`,
          }));
        }
        return;
      }
      // Validate Content-Type before reading body as an event stream.
      const contentType = response.headers.get("Content-Type") ?? "";
      if (!response.ok || !contentType.includes("text/event-stream")) {
        drop(`Unexpected response: ${response.status}`);
        return;
      }
      const reader = response.body?.getReader();
      if (!reader) {
        drop("No response body");
        return;
      }

      // Validated: the subscription is open. Subscribe first, THEN reconcile the record, so a terminal
      // published after the subscription is on the stream and any earlier one is in the record.
      attempt = 0;
      const reconnecting = everConnected;
      everConnected = true;
      if (!unmounted) {
        setState((prev) => ({ ...prev, stale: false, connectionError: null }));
      }
      if (reconnecting && watchedRunId) void reconcile(watchedRunId, conn);

      try {
        const finished = { terminal: false };
        await readRunStatusEvents(reader, (event) => {
          finished.terminal = handleEvent(event);
          return finished.terminal;
        });
        if (finished.terminal || unmounted || conn.signal.aborted) return;
        drop("Connection dropped");
      } catch (err) {
        if ((err as Error).name === "AbortError" || conn.signal.aborted) return;
        drop("Connection dropped");
      }
    }

    void connect();

    return () => {
      unmounted = true;
      clearTimeout(retryTimer);
      connection?.abort();
    };
  }, [active, pipelineId]);

  return state;
}
