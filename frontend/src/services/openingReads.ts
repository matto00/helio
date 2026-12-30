// HEL-2276 D10 -- opening a dashboard the user owns: the Output metadata, pipeline summary and history reads its cards
// make while they mount go in one `POST /api/run-reads`. Rows never join, so the first picture is not held up. This
// request is only a saving: when it fails as a whole, every read is sent on its own at once and the card ends as it
// would have without it. Nothing here waits out a `429`; that is for refreshes after a run (`runReadBatch.ts`).

import { registerSessionReset } from "../shared/session/sessionReset";
import { readLines } from "./readLines";
import { cancelledError } from "./runReadErrors";
import {
  add,
  answerLine,
  goSingle,
  MAX_READS,
  noteMissingRoute,
  postRunReads,
  reject,
  type Asked,
  type Item,
  type RunRead,
} from "./runReadItems";

/** How long after a dashboard's panels arrive their cards' first reads are taken to be part of opening it. */
export const OPENING_MS = 3000;
const QUIET_MS = 10;
const LONGEST_MS = 200;

let openUntil = 0;
const collecting = new Map<string, Item>();
let quietTimer: ReturnType<typeof setTimeout> | null = null;
let collectingSince = 0;
const sending = new Set<{ items: Item[]; controller: AbortController }>();

/** Called with a dashboard's panel list, before its cards mount. Someone else's dashboard joins nothing. */
export function setDashboardOpening(ownedByUser: boolean): void {
  openUntil = ownedByUser ? Date.now() + OPENING_MS : 0;
}

/** The read joined to the opening request, or `null` when it is not one of its reads. */
export function joinOpening(asked: Asked): Promise<unknown> | null {
  const now = Date.now();
  const { kind } = asked.read;
  if (now >= openUntil || (kind !== "output" && kind !== "pipeline" && kind !== "history")) {
    return null;
  }
  if (collecting.size === 0) collectingSince = now;
  const key = JSON.stringify(asked.read);
  const isNew = !collecting.has(key);
  const answer = add(collecting, key, asked);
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
  // A lone read is cheaper as the request it always was.
  if (items.length === 1) return goSingle(items[0]);
  for (let from = 0; from < items.length; from += MAX_READS) {
    void send(items.slice(from, from + MAX_READS));
  }
}

async function send(items: Item[]): Promise<void> {
  const batch = { items, controller: new AbortController() };
  sending.add(batch);
  try {
    const response = await postRunReads(items, batch.controller.signal);
    if (response.ok && response.body) {
      await readLines(response.body, (text) => answerLine(items, text));
    } else {
      noteMissingRoute(response.status);
    }
  } catch {
    // Network error, or the stream broke: whatever is unanswered goes singly below.
  } finally {
    sending.delete(batch);
    // Every read still unanswered: refused, failed, or a line that never came.
    if (!batch.controller.signal.aborted) items.forEach(goSingle);
  }
}

/** As `cancelRunReads`: takes out, and rejects as cancelled, every opening read `matches` names. */
export function cancelOpeningReads(matches: (read: RunRead) => boolean): void {
  for (const [key, item] of collecting) {
    if (!matches(item.read)) continue;
    reject(item, cancelledError());
    collecting.delete(key);
  }
  for (const batch of sending) {
    batch.items
      .filter((item) => matches(item.read))
      .forEach((item) => reject(item, cancelledError()));
    if (batch.items.every((item) => item.done)) batch.controller.abort();
  }
}

export function resetOpeningReads(): void {
  cancelOpeningReads(() => true);
  if (quietTimer !== null) clearTimeout(quietTimer);
  quietTimer = null;
  sending.clear();
  openUntil = 0;
}

registerSessionReset("openingReads", {
  covers: [
    "services/openingReads.ts#openUntil",
    "services/openingReads.ts#collecting",
    "services/openingReads.ts#quietTimer",
    "services/openingReads.ts#collectingSince",
    "services/openingReads.ts#sending",
  ],
  reset: resetOpeningReads,
});
