// HEL-2172 design D4 -- the Outputs whose settings (name or configuration) were saved in THIS tab, in server time.
//
// A warm copy (stored in the browser or held in memory) must never render settings older than a save this tab made, yet the
// change signals the tab holds may predate that save for up to two minutes. Every service function that writes an Output's
// settings records the save here, on success, before it returns to any caller (so no unmounted hook can skip it); the warm
// rules (`warmValidity.ts`) read it together with the signal's own `settingsUpdatedAt`.
//
// Dependency-free on purpose: services, the metadata cache and the warm code all import it, and it may import only the
// session registry and the server clock (itself dependency-free).

import { registerSessionReset } from "../../../shared/session/sessionReset";
import { serverNowMs } from "../../dashboards/tabs/serverClock";

const perOutput = new Map<string, number>();
/** A save whose response named no Output (a patch-set or proposal apply): every Output may have changed at or before this. */
let allAt: number | null = null;

/** Records that `outputId`'s settings were saved at `atMs` (the response's own `updatedAt` where it carries one). The larger
 *  time per Output is kept: a response that lands out of order never lowers it. */
export function recordOutputSettingsSaved(outputId: string, atMs: number): void {
  if (!Number.isFinite(atMs)) return;
  const held = perOutput.get(outputId);
  if (held === undefined || atMs > held) perOutput.set(outputId, atMs);
}

/** The session-wide floor: some Output may have changed, at or before `atMs`. */
export function recordAllOutputSettingsChanged(atMs: number): void {
  if (!Number.isFinite(atMs)) return;
  if (allAt === null || atMs > allAt) allAt = atMs;
}

/** The floor at the current server time. Sampled AFTER the response resolved, it is an upper bound on the commit time, so it
 *  never misses a window captured before the save; over-dropping costs one re-read. */
export function recordAllOutputSettingsChangedNow(): void {
  recordAllOutputSettingsChanged(serverNowMs());
}

/** When this tab last saved (or may have saved) `outputId`'s settings, or `null` when it knows of none. */
export function localSettingsAt(outputId: string): number | null {
  const own = perOutput.get(outputId) ?? null;
  if (own === null) return allAt;
  return allAt === null ? own : Math.max(own, allAt);
}

/** Forgets every recorded save (sign-out, and tests). */
export function resetLocalOutputSettings(): void {
  perOutput.clear();
  allAt = null;
}

registerSessionReset("localOutputSettings", {
  covers: [
    "features/panels/state/localOutputSettings.ts#perOutput",
    "features/panels/state/localOutputSettings.ts#allAt",
  ],
  reset: resetLocalOutputSettings,
});
