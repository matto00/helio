// HEL-2276 D10/D11 -- the reads a finished run makes the page repeat, joined into `POST /api/run-reads`. For 500 ms after
// an announcement (`openRunReadWindow`) the read functions join a batch; otherwise they send their single request (or,
// while a dashboard is opening, join `openingReads.ts`). A refused batch waits `Retry-After` and is sent again; the page
// keeps at most one waiting, and the re-reads after later runs join it. A read made because something mounted never
// waits: it goes on its own, so a card or a line that has just appeared is not left empty.

import { registerSessionReset } from "../shared/session/sessionReset";
import { clearDelay, noteRefused } from "./updatesDelayed";
import { cancelledError, networkError, statusError } from "./runReadErrors";
import { readLines } from "./readLines";
import { cancelOpeningReads, joinOpening, resetOpeningReads } from "./openingReads";
import {
  add,
  answerLine,
  goSingle,
  MAX_READS,
  noteMissingRoute,
  postRunReads,
  reject,
  releaseMountReads,
  resetMissingRoute,
  singlesOnly,
  type Asked,
  type Item,
  type RunRead,
} from "./runReadItems";

export { SINGLES_MS, type RunRead } from "./runReadItems";

export const WINDOW_MS = 500;
const QUIET_MS = 50;
const LONGEST_MS = 200;

interface Sending {
  items: Item[];
  controller: AbortController;
  since: number;
  /** True while this is a refused batch on its way again, unanswered. */
  repeating: boolean;
}

let windowUntil = 0;
/** True in the synchronous turn that opened the window: a read asked then is a re-read after a run. */
let rereading = false;
const collecting = new Map<string, Item>();
let quietTimer: ReturnType<typeof setTimeout> | null = null;
let collectingSince = 0;
const sending = new Set<Sending>();
/** The one batch waiting out a refusal. */
let refused: { items: Map<string, Item>; timer: ReturnType<typeof setTimeout> } | null = null;
const idleListeners = new Set<() => void>();

/** Called just before the re-reads of a run are asked for, in the same turn. */
export function openRunReadWindow(): void {
  windowUntil = Date.now() + WINDOW_MS;
  rereading = true;
  void Promise.resolve().then(() => {
    rereading = false;
  });
}

/** True while `read` waits in a refused batch and the caller is not a re-read: a shared cache must not hand such a
 *  caller the waiting promise. */
export function waitsForRepeat(read: RunRead): boolean {
  return !rereading && refused !== null && refused.items.has(JSON.stringify(read));
}

/** True while reads are being joined, i.e. the caller is part of a refresh after a run. */
export function isRunReadWindowOpen(): boolean {
  return Date.now() < windowUntil;
}

/** `waiting` while a refused batch waits; `since` is when the oldest joint read still unanswered was sent. */
export function runReadsState(): { waiting: boolean; idle: boolean; since: number } {
  const since = Math.min(...[...sending].map((s) => s.since), Number.POSITIVE_INFINITY);
  const idle = refused === null && sending.size === 0 && collecting.size === 0;
  return { waiting: refused !== null, idle, since };
}

export function onRunReadsIdle(listener: () => void): () => void {
  idleListeners.add(listener);
  return () => {
    idleListeners.delete(listener);
  };
}

/** "Updates delayed" belongs to a refused batch: once none waits or is being repeated, the words go. */
function settleNotice(): void {
  if (refused === null && ![...sending].some((batch) => batch.repeating)) clearDelay("reads");
}

function notifyIfIdle(): void {
  if (runReadsState().idle) for (const listener of [...idleListeners]) listener();
}

/** `single()` itself, or the same read joined into a batch and its line's body passed through `fromBody`.
 *  `joinable` is asked for by name, by the dashboard's cards and meta row; every other read is its own request. */
export function runReadGet<T>(
  read: RunRead,
  single: () => Promise<T>,
  fromBody: (body: unknown) => T,
  joinable = false,
): Promise<T> {
  const now = Date.now();
  if (!joinable || singlesOnly()) return single();
  const key = JSON.stringify(read);
  const open = now < windowUntil;
  const asked: Asked = { read, single, fromBody };
  // A joinable rows read is the refresh path's by definition.
  const mayWait = read.kind === "rows" || rereading;
  if (refused !== null && mayWait && (open || refused.items.has(key))) {
    return add(refused.items, key, asked, true) as Promise<T>;
  }
  // While a batch waits, a mount read is collected into nothing that could be refused after it.
  if (!open || (refused !== null && !mayWait)) {
    return (joinOpening(asked) as Promise<T> | null) ?? single();
  }
  if (collecting.size === 0) collectingSince = now;
  const isNew = !collecting.has(key);
  const answer = add(collecting, key, asked, mayWait) as Promise<T>;
  if (isNew) {
    if (quietTimer !== null) clearTimeout(quietTimer);
    const wait = Math.max(0, Math.min(QUIET_MS, collectingSince + LONGEST_MS - now));
    quietTimer = setTimeout(sendCollected, wait);
  }
  return answer;
}

function sendCollected(): void {
  quietTimer = null;
  const items = [...collecting.values()];
  collecting.clear();
  sendAll(items);
}

function sendAll(items: Item[], repeating = false): void {
  for (let from = 0; from < items.length; from += MAX_READS) {
    void send(items.slice(from, from + MAX_READS), repeating);
  }
}

function retryAfterMs(response: Response): number {
  const seconds = Number(response.headers.get("Retry-After"));
  const base = Number.isFinite(seconds) && seconds > 0 ? seconds : 1;
  return Math.round(base * 1000 * (1 + 0.2 * Math.random()));
}

function waitAndRepeat(all: Item[], wait: number): void {
  const items = all.filter(releaseMountReads);
  if (items.length === 0) return;
  noteRefused("reads");
  const held = refused?.items ?? new Map<string, Item>();
  for (const item of items) {
    const key = JSON.stringify(item.read);
    const already = held.get(key);
    if (already) already.waiters.push(...item.waiters);
    else held.set(key, item);
  }
  if (refused !== null) clearTimeout(refused.timer);
  const timer = setTimeout(() => {
    refused = null;
    sendAll([...held.values()], true);
    notifyIfIdle();
  }, wait);
  refused = { items: held, timer };
}

/** The server's answer to the whole request, when it is not a stream of lines. */
function refusedAsAWhole(response: Response, items: Item[]): void {
  const { status } = response;
  if (status === 429) return waitAndRepeat(items, retryAfterMs(response));
  if (status === 401) {
    // One read goes singly, so the usual sign-out runs.
    const [first, ...rest] = items;
    goSingle(first);
    rest.forEach((item) => reject(item, statusError(401, null)));
  } else if (status < 500) {
    // An older server without the route, or a request it will not take: the single requests work.
    noteMissingRoute(status);
    items.forEach(goSingle);
  } else {
    items.forEach((item) => reject(item, statusError(status, null)));
  }
}

async function send(all: Item[], repeating: boolean): Promise<void> {
  const items = all.filter((item) => !item.done);
  if (items.length === 0) return;
  const controller = new AbortController();
  const batch: Sending = { items, controller, since: Date.now(), repeating };
  sending.add(batch);
  try {
    const response = await postRunReads(items, batch.controller.signal);
    if (batch.controller.signal.aborted) return;
    if (!response.ok || !response.body) return refusedAsAWhole(response, items);
    batch.repeating = false;
    settleNotice();
    await readLines(response.body, (text) => answerLine(items, text));
    // A line that never came fails as a failed single read does.
    items.forEach((item) => reject(item, networkError()));
  } catch {
    items.forEach((item) => reject(item, networkError()));
  } finally {
    sending.delete(batch);
    settleNotice();
    notifyIfIdle();
  }
}

/** Takes out, and rejects as cancelled, every joined read `matches` names. An emptied batch ends. */
export function cancelRunReads(matches: (read: RunRead) => boolean): void {
  cancelOpeningReads(matches);
  const drop = (items: Map<string, Item>) => {
    for (const [key, item] of items) {
      if (!matches(item.read)) continue;
      reject(item, cancelledError());
      items.delete(key);
    }
  };
  drop(collecting);
  if (refused !== null) {
    drop(refused.items);
    if (refused.items.size === 0) {
      clearTimeout(refused.timer);
      refused = null;
    }
  }
  for (const batch of sending) {
    batch.items
      .filter((item) => matches(item.read))
      .forEach((item) => reject(item, cancelledError()));
    if (batch.items.every((item) => item.done)) {
      batch.controller.abort();
      batch.repeating = false;
    }
  }
  settleNotice();
  notifyIfIdle();
}

/** Sign-out (and tests): aborts, rejects and forgets everything, so nothing of one user is sent for the next. */
export function resetRunReadBatch(): void {
  cancelRunReads(() => true);
  if (quietTimer !== null) clearTimeout(quietTimer);
  quietTimer = null;
  sending.clear();
  windowUntil = 0;
  rereading = false;
  resetOpeningReads();
  resetMissingRoute();
  clearDelay("reads");
}

registerSessionReset("runReadBatch", {
  covers: [
    "services/runReadBatch.ts#collecting",
    "services/runReadBatch.ts#sending",
    "services/runReadBatch.ts#refused",
    "services/runReadBatch.ts#quietTimer",
    "services/runReadBatch.ts#collectingSince",
    "services/runReadBatch.ts#windowUntil",
    "services/runReadBatch.ts#rereading",
    "services/runReadItems.ts#singlesUntil",
  ],
  reset: resetRunReadBatch,
});
