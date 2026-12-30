// HEL-2276 D8 -- the page's one run stream (`POST /api/run-events`) for every watched pipeline, one per 100. A change of
// the watched set settles first (150 ms without a change, at most 500), then a new stream is opened and the old one is
// closed once the new one is accepted. A refused or dropped stream retries with backoff; 40 s without a byte is a drop.
// A stream that does not get through is remembered for the visit (`streamHeldMemory.ts`).

import { apiUrl } from "../../../services/apiUrl";
import { CSRF_HEADER, CSRF_HEADER_VALUE } from "../../../services/csrfHeader";
import { readLines } from "../../../services/readLines";
import { clearDelay, noteRefused } from "../../../services/updatesDelayed";
import { createStreamHeldMemory, type OpeningEnd } from "./streamHeldMemory";

export interface SnapshotRun {
  runId: string;
  status: string;
  ageMs: number;
}

export interface RunStreamHandlers {
  latestRuns: (pipelineId: string, runs: SnapshotRun[]) => void;
  runStatus: (pipelineId: string, status: string, runId: string | undefined) => void;
  /** True while the stream cannot be had (an older server, 3 failures in a row, or remembered as not getting through). */
  unavailable: (unavailable: boolean) => void;
}

const SETTLE_MS = 150;
const SETTLE_LONGEST_MS = 500;
const SILENCE_MS = 40_000;
/** The server answers within 20 s and sends `latest-runs` at once. A stream counts as accepted only when that whole
 *  message is here, so one that is never answered, held back, trickled or passed on in blocks is a failure and leads to
 *  the fallback. The limit is not restarted by single bytes or comments before it. */
const FIRST_MESSAGE_MS = 25_000;
const IDS_PER_STREAM = 100;
const FAILURES_BEFORE_FALLBACK = 3;

/** Bounded exponential backoff (design D6 of HEL-1094): 1s, 2s, 4s, ... capped at 30s. */
export function computeRetryDelayMs(attempt: number): number {
  return Math.min(1000 * 2 ** attempt, 30_000);
}

/** Up to 20 % on top, so pages do not all return at once after a deploy. */
const jittered = (ms: number) => Math.round(ms * (1 + 0.2 * Math.random()));

interface Connection {
  ids: string[];
  controller: AbortController;
  timer: ReturnType<typeof setTimeout> | null;
  attempt: number;
  accepted: boolean;
  failing: boolean;
  /** When the opening under way started; `null` once it has been judged, or when none is. */
  openedAt: number | null;
}

export function createRunEventStream(handlers: RunStreamHandlers) {
  let wanted: string[] = [];
  // The set the current streams were opened for; `null` asks the next settle to open anew whatever it holds.
  let openedKey: string | null = "";
  let current: Connection[] = [];
  let retiring: Connection[] = [];
  let settleTimer: ReturnType<typeof setTimeout> | null = null;
  let changedAt = 0;
  const memory = createStreamHeldMemory(jittered);

  function report(): void {
    handlers.unavailable(current.some((c) => c.failing));
  }

  /** Judges the opening of `connection`, if one is under way and still unanswered. */
  function judge(connection: Connection, how: OpeningEnd): void {
    const startedAt = connection.openedAt;
    if (startedAt === null) return;
    connection.openedAt = null;
    if (!memory.ended(startedAt, how)) return;
    for (const c of current) if (!c.accepted) c.failing = true;
    report();
  }

  function close(connection: Connection): void {
    if (connection.timer !== null) clearTimeout(connection.timer);
    connection.timer = null;
    judge(connection, "closed");
    connection.controller.abort();
  }

  function retireOld(): void {
    if (current.every((c) => c.accepted)) {
      retiring.forEach(close);
      retiring = [];
    }
  }

  function retry(connection: Connection, delay: number): void {
    // A replaced or closed stream is not reopened.
    if (!current.includes(connection)) return;
    connection.timer = setTimeout(
      () => {
        connection.timer = null;
        void open(connection);
      },
      Math.max(delay, memory.waitMs()),
    );
  }

  /** The first opening of a new connection: at once, unless a remembered stream makes it wait. */
  function start(connection: Connection): void {
    if (memory.waitMs() > 0) retry(connection, 0);
    else void open(connection);
  }

  function failed(connection: Connection, immediately: boolean): void {
    if (!current.includes(connection)) return;
    const delay = jittered(computeRetryDelayMs(connection.attempt));
    connection.attempt += 1;
    if (immediately || connection.attempt >= FAILURES_BEFORE_FALLBACK) {
      connection.failing = true;
      report();
    }
    retry(connection, delay);
  }

  /** The server asked: open the next stream first, and keep this one until it is accepted. */
  function replace(connection: Connection): void {
    const at = current.indexOf(connection);
    if (at < 0) return;
    const next = connect(connection.ids);
    current[at] = next;
    retiring.push(connection);
    void open(next);
  }

  function dispatch(connection: Connection, event: string, data: string): void {
    let parsed: unknown;
    try {
      parsed = JSON.parse(data);
    } catch {
      return;
    }
    if (event === "latest-runs") {
      if (!connection.accepted) accept(connection);
      const { pipelines } = parsed as {
        pipelines?: { pipelineId: string; runs: SnapshotRun[] }[];
      };
      pipelines?.forEach((p) => handlers.latestRuns(p.pipelineId, p.runs));
    } else if (event === "run-status") {
      const run = parsed as { pipelineId?: string; status?: string; runId?: string };
      if (run.pipelineId && run.status) handlers.runStatus(run.pipelineId, run.status, run.runId);
    } else if (event === "reopen") {
      replace(connection);
    }
  }

  async function read(connection: Connection, body: ReadableStream<Uint8Array>): Promise<void> {
    let silence: ReturnType<typeof setTimeout> | undefined;
    const listen = (ms: number) => {
      clearTimeout(silence);
      silence = setTimeout(() => connection.controller.abort(), ms);
    };
    // Before the first message, bytes change nothing: the opening's limit keeps running.
    const heard = () => {
      if (connection.accepted) listen(SILENCE_MS);
    };
    const { signal } = connection.controller;
    let event = "";
    let fail: (reason: unknown) => void = () => undefined;
    const aborted = new Promise<never>((_, reject) => (fail = reject));
    const onAbort = () => fail(new Error("closed"));
    signal.addEventListener("abort", onAbort, { once: true });
    listen(FIRST_MESSAGE_MS);
    try {
      // Raced against the abort: a body that does not end on an abort must not keep the watchdog from acting.
      await Promise.race([
        aborted,
        readLines(
          body,
          (line) => {
            if (line.startsWith("event:")) event = line.slice("event:".length).trim();
            else if (line.startsWith("data:")) {
              dispatch(connection, event, line.slice("data:".length).trim());
              heard(); // the chunk that completed the first message was heard before it was read
              event = "";
            } else if (line === "") event = "";
          },
          heard,
        ),
      ]);
    } finally {
      clearTimeout(silence);
      signal.removeEventListener("abort", onAbort);
    }
  }

  function accept(connection: Connection): void {
    connection.openedAt = null;
    memory.answered();
    if (!current.includes(connection)) return;
    connection.accepted = true;
    connection.attempt = 0;
    connection.failing = false;
    clearDelay("stream");
    retireOld();
    report();
  }

  async function open(connection: Connection): Promise<void> {
    const controller = new AbortController();
    connection.controller = controller;
    connection.accepted = false;
    connection.openedAt = memory.started();
    let response: Response | null = null;
    const unanswered = setTimeout(() => controller.abort(), FIRST_MESSAGE_MS);
    try {
      response = await fetch(apiUrl("/api/run-events"), {
        method: "POST",
        credentials: "include",
        headers: { "Content-Type": "application/json", [CSRF_HEADER]: CSRF_HEADER_VALUE },
        body: JSON.stringify({ pipelineIds: connection.ids }),
        signal: controller.signal,
      });
    } catch {
      response = null;
    } finally {
      clearTimeout(unanswered);
    }
    // Closed meanwhile (replaced, the set emptied, or sign-out): nothing more to do.
    if (!current.includes(connection) || controller !== connection.controller) return;
    if (response?.status === 429) {
      judge(connection, "refused");
      noteRefused("stream");
      const seconds = Number(response.headers.get("Retry-After"));
      return retry(connection, jittered((seconds > 0 ? seconds : 1) * 1000));
    }
    const type = response?.headers.get("Content-Type") ?? "";
    if (!response?.ok || !response.body || !type.includes("text/event-stream")) {
      judge(connection, response === null || response.status === 504 ? "silent" : "failed");
      return failed(connection, response?.status === 404 || response?.status === 405);
    }
    try {
      await read(connection, response.body);
    } catch {
      // A drop, or silence: the same as a stream that ends without saying so.
    }
    if (controller === connection.controller) {
      judge(connection, "silent");
      failed(connection, false);
    }
  }

  function connect(ids: string[]): Connection {
    return {
      ids,
      controller: new AbortController(),
      timer: null,
      attempt: 0,
      accepted: false,
      failing: memory.learned,
      openedAt: null,
    };
  }

  function apply(): void {
    settleTimer = null;
    const key = wanted.join(",");
    if (key === openedKey) {
      // Left and returned to within the wait: the reading that stopped when nothing was watched has to start again.
      if (current.some((c) => c.failing)) report();
      return;
    }
    openedKey = key;
    for (const old of current) {
      // Only an accepted stream is worth keeping until its successor is.
      if (old.accepted) {
        retiring.push(old);
        if (old.timer !== null) clearTimeout(old.timer);
      } else close(old);
    }
    current = [];
    for (let from = 0; from < wanted.length; from += IDS_PER_STREAM) {
      current.push(connect(wanted.slice(from, from + IDS_PER_STREAM)));
    }
    if (current.length === 0) {
      retiring.forEach(close);
      retiring = [];
      clearDelay("stream");
      report();
      return;
    }
    if (memory.learned) report();
    current.forEach(start);
  }

  // What was in the way may be gone with the old network: try now. Without a remembered stream nothing changes.
  window.addEventListener("online", () => {
    if (!memory.mayTryNow()) return;
    for (const connection of current) {
      if (connection.timer === null) continue;
      clearTimeout(connection.timer);
      connection.timer = null;
      void open(connection);
    }
  });

  return {
    watch(pipelineIds: Iterable<string>): void {
      wanted = [...pipelineIds].sort();
      const now = Date.now();
      if (settleTimer === null) {
        if (wanted.join(",") === openedKey) return;
        changedAt = now;
      } else clearTimeout(settleTimer);
      settleTimer = setTimeout(
        apply,
        Math.max(0, Math.min(SETTLE_MS, changedAt + SETTLE_LONGEST_MS - now)),
      );
    },
    /** An event arrived for a pipeline nobody watched just then: the next settle opens anew, to be told again. */
    forgetOpened(): void {
      openedKey = null;
    },
    /** Sign-out (and tests): closes everything at once and forgets the watched set and what was remembered. */
    reset(): void {
      if (settleTimer !== null) clearTimeout(settleTimer);
      settleTimer = null;
      for (const connection of [...current, ...retiring]) {
        connection.openedAt = null; // closing for a sign-out teaches nothing
        close(connection);
      }
      memory.forget();
      current = [];
      retiring = [];
      wanted = [];
      openedKey = "";
      clearDelay("stream");
    },
  };
}
