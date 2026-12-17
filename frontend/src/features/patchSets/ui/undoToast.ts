import type { NameIndex } from "../../../shared/resourceNames";
import type { ToastInput } from "../../toasts/state/toastsSlice";
import type { PatchSet, PatchSetUndoResponse } from "../types/patchSet";
import { describeUndoChange } from "../undoChangeText";

/** How long a toast with a full-sentence reason stays up (a kept data source, or an apply whose Undo is not offered):
 *  the default auto-dismiss would not leave time to read it. */
export const LONG_TOAST_DURATION_MS = 12000;

/** `restored` and `recreated` are undone. Everything else (`failed`, `notAttempted`, a status this client does not
 *  know) is not: an unknown status leans toward honesty. */
function wasUndone(status: string): boolean {
  return status === "restored" || status === "recreated";
}

/** The toast shown after an undo the server answered 200 to (HEL-1493, HEL-2179).
 *  - Every edit undone: a plain `Undone.` success, or (HEL-1493) a warning adding one line per inline source undo
 *    kept, each using that source's own `reason`.
 *  - Some edits not undone: a warning that says so, with one line per change not undone (never merged, so the count of
 *    what is left is never under-reported), then the kept-source lines.
 *  - No edit undone: an error saying nothing was undone, with the same lines.
 *  Lines are separated by `\n`, which `.toast__message` renders as line breaks. */
export function undoResultToast(
  response: PatchSetUndoResponse,
  patchSet: PatchSet,
  nameIndex: NameIndex,
): ToastInput {
  const keptLines = response.edits
    .flatMap((edit) => edit.inlineSources ?? [])
    .filter((source) => source.result === "kept")
    .map((source) => {
      const reason = source.reason ?? "";
      return source.name
        ? `Kept data source "${source.name}": ${reason}`
        : `Kept a data source: ${reason}`;
    });
  const notUndone = response.edits
    .filter((outcome) => !wasUndone(outcome.status))
    .sort((a, b) => a.index - b.index);
  if (notUndone.length === 0) {
    if (keptLines.length === 0) return { variant: "success", message: "Undone." };
    return {
      variant: "warning",
      message: ["Undone.", ...keptLines].join("\n"),
      duration: LONG_TOAST_DURATION_MS,
    };
  }
  const changeLines = notUndone.map(
    (outcome) => `- ${describeUndoChange(patchSet.edits[outcome.index], nameIndex)}`,
  );
  if (notUndone.length === response.edits.length) {
    return {
      variant: "error",
      message: [
        "Nothing was undone. These changes could not be undone:",
        ...changeLines,
        ...keptLines,
      ].join("\n"),
      duration: LONG_TOAST_DURATION_MS,
    };
  }
  return {
    variant: "warning",
    message: [
      "Partly undone. These changes were not undone:",
      ...changeLines,
      "Everything else was undone.",
      ...keptLines,
    ].join("\n"),
    duration: LONG_TOAST_DURATION_MS,
  };
}
