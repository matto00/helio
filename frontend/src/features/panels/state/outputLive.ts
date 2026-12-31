// HEL-2258 — the `live` flag of each Output, as the last owner-route read gave it. Kept apart from the metadata cache so a
// badge holds its last answer while the metadata is being read again, and follows that read when it lands.

import { declareSessionResetCoverage } from "../../../shared/session/sessionReset";
import { onFreshnessReset } from "./outputFreshness";

const knownLive = new Map<string, boolean>();
const liveListeners = new Set<() => void>();
onFreshnessReset(() => knownLive.clear());
declareSessionResetCoverage(
  "features/panels/state/outputLive.ts",
  ["knownLive"],
  "outputFreshness",
);

export function subscribeOutputLive(listener: () => void): () => void {
  liveListeners.add(listener);
  return () => {
    liveListeners.delete(listener);
  };
}

export function getKnownOutputLive(outputId: string): boolean {
  return knownLive.get(outputId) ?? false;
}

export function noteOutputLive(outputId: string, live: boolean): void {
  if (getKnownOutputLive(outputId) === live) return;
  knownLive.set(outputId, live);
  for (const listener of [...liveListeners]) listener();
}

/** A restored copy is older than any read, so it only says something about an Output nothing has been noted for. */
export function noteRestoredOutputLive(outputId: string, live: boolean): void {
  if (!knownLive.has(outputId)) noteOutputLive(outputId, live);
}
