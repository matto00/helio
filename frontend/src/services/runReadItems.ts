// HEL-2276 D10 -- one read waiting to be carried by `POST /api/run-reads`, and what both collectors (after a run:
// `runReadBatch.ts`; on opening a dashboard: `openingReads.ts`) do with it.

import { apiUrl } from "./apiUrl";
import { CSRF_HEADER, CSRF_HEADER_VALUE } from "./csrfHeader";
import { statusError } from "./runReadErrors";

export type RunRead =
  | {
      kind: "rows";
      outputId: string;
      offset: number;
      limit: number;
      sort?: string;
      filter?: string;
    }
  | { kind: "output" | "history" | "insight"; outputId: string }
  | { kind: "pipeline"; pipelineId: string };

export const MAX_READS = 100;
/** How long reads go singly after a server without the route answered. */
export const SINGLES_MS = 60_000;

interface Waiter {
  resolve: (body: unknown) => void;
  reject: (error: unknown) => void;
  /** True for a re-read after a run: only that may wait out a refused batch. */
  mayWait: boolean;
}

export interface Item {
  read: RunRead;
  single: () => Promise<unknown>;
  /** What the single function makes of the single route's body, applied to a joint line's. */
  fromBody: (body: unknown) => unknown;
  waiters: Waiter[];
  done: boolean;
}

export type Asked = Pick<Item, "read" | "single" | "fromBody">;

export function add(
  into: Map<string, Item>,
  key: string,
  asked: Asked,
  mayWait = false,
): Promise<unknown> {
  let item = into.get(key);
  if (!item) {
    item = { ...asked, waiters: [], done: false };
    into.set(key, item);
  }
  const waiters = item.waiters;
  return new Promise<unknown>((resolve, reject) => waiters.push({ resolve, reject, mayWait }));
}

/** Gives the askers that may not wait their own request at once, and leaves the others with the item. False when
 *  nothing is left to repeat. */
export function releaseMountReads(item: Item): boolean {
  if (item.done) return false;
  const now = item.waiters.filter((w) => !w.mayWait);
  if (now.length === 0) return true;
  item.waiters = item.waiters.filter((w) => w.mayWait);
  item.single().then(
    (body) => now.forEach((w) => w.resolve(body)),
    (error: unknown) => now.forEach((w) => w.reject(error)),
  );
  if (item.waiters.length === 0) item.done = true;
  return !item.done;
}

function settle(item: Item, act: (waiter: Waiter) => void): void {
  if (item.done) return;
  item.done = true;
  item.waiters.forEach(act);
}
export const resolve = (item: Item, body: unknown) => settle(item, (w) => w.resolve(body));
export const reject = (item: Item, error: unknown) => settle(item, (w) => w.reject(error));

export function goSingle(item: Item): void {
  if (item.done) return;
  item.single().then(
    (body) => resolve(item, body),
    (error: unknown) => reject(item, error),
  );
}

export function answerLine(items: Item[], text: string): void {
  const line = JSON.parse(text) as { index: number; status: number; body: unknown };
  const item = items[line.index];
  if (!item) return;
  if (line.status < 200 || line.status >= 300)
    return reject(item, statusError(line.status, line.body));
  try {
    resolve(item, item.fromBody(line.body));
  } catch (error) {
    reject(item, error);
  }
}

export function postRunReads(items: Item[], signal: AbortSignal): Promise<Response> {
  return fetch(apiUrl("/api/run-reads"), {
    method: "POST",
    credentials: "include",
    headers: { "Content-Type": "application/json", [CSRF_HEADER]: CSRF_HEADER_VALUE },
    body: JSON.stringify({ reads: items.map((item) => item.read) }),
    signal,
  });
}

let singlesUntil = 0;

/** True while reads go singly because a server without the route answered. */
export function singlesOnly(): boolean {
  return Date.now() < singlesUntil;
}

export function noteMissingRoute(status: number): void {
  if (status === 404 || status === 405) singlesUntil = Date.now() + SINGLES_MS;
}

export function resetMissingRoute(): void {
  singlesUntil = 0;
}
