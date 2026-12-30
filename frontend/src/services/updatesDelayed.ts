// HEL-2276 D11 -- "Updates delayed": a refresh, or the run stream, has been refused with 429 and has waited 3 s in total.
// A page-wide fact, shown by the dashboard meta row and the phone caption. Kept apart from the services that set it, so
// the UI reads it without importing them.

import { useSyncExternalStore } from "react";

import { registerSessionReset } from "../shared/session/sessionReset";

export type DelaySource = "reads" | "stream";

/** How long a refused refresh or stream waits before the page says so. */
export const DELAY_NOTICE_MS = 3_000;

const delayed = new Set<DelaySource>();
const timers = new Map<DelaySource, ReturnType<typeof setTimeout>>();
const listeners = new Set<() => void>();

function notify(): void {
  for (const listener of [...listeners]) listener();
}

/** A refusal: the words appear once `DELAY_NOTICE_MS` of waiting have passed, unless it is cleared first. */
export function noteRefused(source: DelaySource): void {
  if (delayed.has(source) || timers.has(source)) return;
  timers.set(
    source,
    setTimeout(() => {
      timers.delete(source);
      delayed.add(source);
      notify();
    }, DELAY_NOTICE_MS),
  );
}

export function clearDelay(source: DelaySource): void {
  const timer = timers.get(source);
  if (timer !== undefined) clearTimeout(timer);
  timers.delete(source);
  if (delayed.delete(source)) notify();
}

export function areUpdatesDelayed(): boolean {
  return delayed.size > 0;
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function useUpdatesDelayed(): boolean {
  return useSyncExternalStore(subscribe, areUpdatesDelayed);
}

export function resetUpdatesDelayed(): void {
  clearDelay("reads");
  clearDelay("stream");
}

registerSessionReset("updatesDelayed", {
  covers: ["services/updatesDelayed.ts#delayed", "services/updatesDelayed.ts#timers"],
  reset: resetUpdatesDelayed,
});
