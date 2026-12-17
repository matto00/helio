import type { Edit, PatchSet } from "./types/patchSet";

/** The (kind, op) pairs the server can undo (HEL-2176). MIRRORS the `restoreOne` arms of the backend's
 *  `PatchSetUndoService.scala`: change one side, change the other. `undoSupport.test.ts` classifies every schema
 *  kind x op pair, so a new kind fails there until it is listed (or left out, which hides Undo). */
const UNDOABLE: readonly string[] = [
  "panel create",
  "panel update",
  "panel delete",
  "dashboard create",
  "dashboard update",
  "dataSource create",
  "dataSource update",
  "pipeline create",
  "pipeline update",
  "pipelineStep create",
  "pipelineStep update",
  "pipelineStep delete",
  "output create",
  "output update",
];

/** What a reader calls the thing a refused edit removes; never the internal kind name. */
const REMOVED_NOUN: Record<string, string> = {
  output: "an Output",
  dashboard: "a dashboard",
  dataSource: "a data source",
  pipeline: "a pipeline",
  panel: "a panel",
  pipelineStep: "a step",
};

function isUndoable(edit: Edit): boolean {
  return UNDOABLE.includes(`${edit.target.kind} ${edit.op}`);
}

/** True when the server can undo every edit of `patchSet`; undo is all-or-nothing, so one edit it cannot undo makes the
 *  whole set not undoable. */
export function canUndoPatchSet(patchSet: PatchSet): boolean {
  return patchSet.edits.every(isUndoable);
}

/** Plain text saying why Undo is not offered for `patchSet`, naming the first edit that blocks it; null when it can be undone. */
export function undoUnavailableReason(patchSet: PatchSet): string | null {
  const blocker = patchSet.edits.find((edit) => !isUndoable(edit));
  if (!blocker) return null;
  const noun = REMOVED_NOUN[blocker.target.kind];
  return blocker.op === "delete" && noun
    ? `Undo isn't available: removing ${noun} can't be undone.`
    : "Undo isn't available for this change.";
}
