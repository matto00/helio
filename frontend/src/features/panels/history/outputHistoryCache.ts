import {
  isRunReadWindowOpen,
  openRunReadWindow,
  waitsForRepeat,
} from "../../../services/runReadBatch";
import { getSessionEpoch } from "../../../shared/session/sessionEpoch";
import { registerSessionReset } from "../../../shared/session/sessionReset";
import type { OutputHistory } from "./outputHistoryService";

/** HEL-1275 design.md D1 — module-level history cache modelled on `provenanceCache.ts`: the
 *  in-flight promise is shared (N consumers of one Output make one request), the resolved value is
 *  kept for the page lifetime, a rejected load is evicted so a later mount can retry, and a
 *  generation counter stops a load that was in flight at invalidation from repopulating the cache
 *  with a pre-run head. */
const promises = new Map<string, Promise<OutputHistory>>();
const values = new Map<string, OutputHistory>();
const listeners = new Set<() => void>();
const generations = new Map<string, number>();
const retryTimers = new Map<string, ReturnType<typeof setTimeout>>();
let forgottenCount = 0;

/** The run's `succeeded` event is published before the history write lands, so a fan-out refetch
 *  can read the pre-run head; one delayed retry covers that window. */
export const HISTORY_RETRY_DELAY_MS = 1500;

const OUTPUT_KEY = "output:";

export function outputHistoryKey(outputId: string): string {
  return `${OUTPUT_KEY}${outputId}`;
}

export function publicHistoryKey(dashboardId: string, panelId: string): string {
  return `public:${dashboardId}:${panelId}`;
}

export function getCachedHistory(key: string): OutputHistory | undefined {
  return values.get(key);
}

/** Dashboard cards' joined loads still in flight: leaving the dashboard may cancel one. */
const joinedInFlight = new WeakSet<Promise<OutputHistory>>();

/** `join`: the fetcher's read may join the page's joint request (a dashboard card's). A caller that does not join is
 *  never handed such a load still in flight. */
export function loadHistory(
  key: string,
  fetcher: () => Promise<OutputHistory>,
  join = false,
): Promise<OutputHistory> {
  const existing = promises.get(key);
  // Nor is a mount with nothing to show handed one that waits out a refusal.
  const waiting =
    !values.has(key) &&
    key.startsWith(OUTPUT_KEY) &&
    waitsForRepeat({ kind: "history", outputId: key.slice(OUTPUT_KEY.length) });
  if (existing && (!joinedInFlight.has(existing) || (join && !waiting))) return existing;
  const generation = generations.get(key) ?? 0;
  const epoch = getSessionEpoch();
  const promise = fetcher().then(
    (value) => {
      joinedInFlight.delete(promise);
      // HEL-1634: a load that started in an earlier session never lands in this one.
      if ((generations.get(key) ?? 0) === generation && epoch === getSessionEpoch()) {
        values.set(key, value);
        listeners.forEach((l) => l());
      }
      return value;
    },
    (error: unknown) => {
      if (promises.get(key) === promise) promises.delete(key);
      throw error;
    },
  );
  if (join) joinedInFlight.add(promise);
  promises.set(key, promise);
  return promise;
}

/** Drops the in-flight promise and bumps the generation. The last resolved value is KEPT so the
 *  panel does not flash back to its loaded-rows fallback while the refetch is in flight. */
export function invalidateHistory(key: string): void {
  generations.set(key, (generations.get(key) ?? 0) + 1);
  promises.delete(key);
}

/** HEL-2272: the server deleted history points (a draft save that was then undone), so no cached value holds, not even as a
 *  stand-in. Every value goes and mounted consumers read again, so an untouched Output gets its baseline back. */
export function forgetHistories(): void {
  promises.forEach((_, key) => generations.set(key, (generations.get(key) ?? 0) + 1));
  promises.clear();
  values.clear();
  forgottenCount += 1;
  listeners.forEach((l) => l());
}

/** Changes on each `forgetHistories`, for a consumer's load effect. */
export function getForgottenCount(): number {
  return forgottenCount;
}

/** A pipeline run just reached a terminal state: refetch, and if the head did not advance (the
 *  history write may land just after the event), retry once after `HISTORY_RETRY_DELAY_MS`. */
export function refreshHistory(
  key: string,
  fetcher: () => Promise<OutputHistory>,
  join = false,
): void {
  const before = values.get(key)?.current?.capturedAt ?? null;
  invalidateHistory(key);
  const pending = retryTimers.get(key);
  if (pending !== undefined) {
    clearTimeout(pending);
    retryTimers.delete(key);
  }
  const epoch = getSessionEpoch();
  // HEL-2276 D10: a dashboard's run refresh joins its reads, and so does its delayed retry.
  const joined = isRunReadWindowOpen();
  loadHistory(key, fetcher, join).then(
    (value) => {
      if (epoch !== getSessionEpoch()) return;
      if ((value.current?.capturedAt ?? null) !== before) return;
      retryTimers.set(
        key,
        setTimeout(() => {
          retryTimers.delete(key);
          invalidateHistory(key);
          if (joined) openRunReadWindow();
          loadHistory(key, fetcher, join).catch(() => undefined);
        }, HISTORY_RETRY_DELAY_MS),
      );
    },
    () => undefined,
  );
}

export function subscribeHistory(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** HEL-1634: sign-out. Clears the DATA (values, in-flight loads, retry timers) and tells subscribers to re-read an empty
 *  cache; the subscriber set stays so a still-mounted consumer receives the next user's loads. Not the test seam below. */
function clearForSessionEnd(): void {
  promises.clear();
  values.clear();
  generations.clear();
  retryTimers.forEach((t) => clearTimeout(t));
  retryTimers.clear();
  listeners.forEach((l) => l());
}

registerSessionReset("outputHistoryCache", {
  covers: [
    "features/panels/history/outputHistoryCache.ts#promises",
    "features/panels/history/outputHistoryCache.ts#values",
    "features/panels/history/outputHistoryCache.ts#generations",
    "features/panels/history/outputHistoryCache.ts#retryTimers",
    // Weak: it holds only loads that `promises` (cleared here) or a caller still holds.
    "features/panels/history/outputHistoryCache.ts#joinedInFlight",
  ],
  reset: clearForSessionEnd,
});

/** Test seam. */
export function resetHistoryCache(): void {
  promises.clear();
  values.clear();
  listeners.clear();
  generations.clear();
  retryTimers.forEach((t) => clearTimeout(t));
  retryTimers.clear();
}
