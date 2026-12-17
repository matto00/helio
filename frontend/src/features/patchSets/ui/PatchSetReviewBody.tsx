import { InlineError } from "../../../shared/chrome/InlineError";
import {
  EMPTY_NAME_INDEX,
  kindFromWire,
  resourceLabel,
  type NameIndex,
} from "../../../shared/resourceNames";
import type { PatchSetPreviewResponse, PatchSetStaleRejection } from "../types/patchSet";
import { PatchSetEditRow } from "./PatchSetEditRow";
import "./PatchSetReview.css";

export interface PatchSetReviewBodyProps {
  preview: PatchSetPreviewResponse;
  /** Names for the objects the patch set targets (HEL-2042); defaults to knowing none. */
  nameIndex?: NameIndex;
  error?: string | null;
  /** HEL-1458: apply was refused because these targets changed since the preview. */
  conflict?: PatchSetStaleRejection | null;
}

/** "edit 2 (the Revenue panel), edit 3 (an Output)": the changed targets by name, else by kind, never by id. */
function staleTargetNames(conflict: PatchSetStaleRejection, index: NameIndex): string {
  return conflict.staleTargets
    .map((t) => {
      const kind = kindFromWire(t.kind);
      const label = kind === undefined ? "an item" : resourceLabel({ kind, id: t.id }, index);
      return `edit ${t.index + 1} (${label})`;
    })
    .join(", ");
}

/** The stale refusal as a sentence (HEL-1458); the conversation card shows it beside its actions (HEL-2043). */
export function staleConflictMessage(conflict: PatchSetStaleRejection, index: NameIndex): string {
  return `Nothing was applied: ${staleTargetNames(conflict, index)} changed since this preview. Re-preview to review the current state.`;
}

/** The content of the patch-set review (HEL-408), without modal chrome (split out by HEL-2043 so the in-conversation card
 *  renders it inline): each edit as a readable summary (HEL-2042): what it is, its name, and the changed fields with
 *  before and after (nested changes by path); the raw before/after JSON sits behind each edit's "Show details". */
export function PatchSetReviewBody({
  preview,
  nameIndex = EMPTY_NAME_INDEX,
  error,
  conflict,
}: PatchSetReviewBodyProps) {
  const edits = preview.edits;
  return (
    <div className="patch-set-review__body">
      <p className="eyebrow patch-set-review__section-label">
        {edits.length} edit{edits.length === 1 ? "" : "s"}
      </p>
      {edits.length === 0 ? (
        <p className="patch-set-review__empty">This patch set has no edits.</p>
      ) : (
        <ul className="patch-set-review__edits">
          {edits.map((edit) => (
            <PatchSetEditRow key={edit.index} edit={edit} nameIndex={nameIndex} />
          ))}
        </ul>
      )}

      <InlineError error={error} />
      {conflict && (
        <InlineError variant="banner" error={staleConflictMessage(conflict, nameIndex)} />
      )}
    </div>
  );
}
