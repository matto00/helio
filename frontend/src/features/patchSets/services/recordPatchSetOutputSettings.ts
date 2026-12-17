// HEL-2172 design D4.3: which Outputs a patch-set apply or undo changed, read from its response, recorded in the same-tab
// registry. Called from the service functions only (never a thunk or hook), so a caller that unmounted cannot skip it.

import {
  recordAllOutputSettingsChangedNow,
  recordOutputSettingsSaved,
} from "../../panels/state/localOutputSettings";
import type { PatchSet } from "../types/patchSet";

interface OutcomeLike {
  index: number;
  status: string;
  resultingState?: Record<string, unknown> | null;
}

/** The instant a restored/resulting state names for its own Output: `{id, updatedAt}`, or null when it carries neither. */
function namedSave(state: Record<string, unknown> | null | undefined) {
  if (!state || typeof state.id !== "string") return null;
  const at = typeof state.updatedAt === "string" ? Date.parse(state.updatedAt) : Number.NaN;
  return { id: state.id, at: Number.isFinite(at) ? at : null };
}

/** Per Output when the response names it with its `updatedAt` (exact); otherwise the session floor, sampled after the response.
 *  `patchSet` is the applied request (an apply: an `output` update edit with no named save raises the floor); `null` for an
 *  undo, which holds only outcomes (an outcome that restored something without any state raises the floor). */
export function recordOutputSettingsFromOutcomes(
  outcomes: readonly OutcomeLike[],
  patchSet: PatchSet | null,
): void {
  for (const outcome of outcomes) {
    const named = namedSave(outcome.resultingState);
    if (patchSet !== null) {
      const edit = patchSet.edits[outcome.index];
      if (!edit || edit.target.kind !== "output" || edit.op === "create") continue;
      if (named?.at != null) recordOutputSettingsSaved(edit.target.id ?? named.id, named.at);
      else recordAllOutputSettingsChangedNow();
    } else if (named !== null) {
      if (named.at !== null) recordOutputSettingsSaved(named.id, named.at);
    } else if (outcome.status === "restored" || outcome.status === "recreated") {
      recordAllOutputSettingsChangedNow();
    }
  }
}
