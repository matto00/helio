import { Modal } from "../../../shared/ui/Modal";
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

interface PatchSetReviewProps {
  preview: PatchSetPreviewResponse;
  /** Names for the objects the patch set targets (HEL-2042); defaults to knowing none. */
  nameIndex?: NameIndex;
  applying: boolean;
  error?: string | null;
  /** HEL-1458: apply was refused because these targets changed since the preview. While set, Accept is replaced by
   *  Re-preview — applying the stale diff again would only be refused again. */
  conflict?: PatchSetStaleRejection | null;
  /** Called on Re-preview: the caller fetches a fresh preview (and fresh fingerprints). */
  onRepreview?: () => void;
  /** Called on accept — the caller applies the SAME patch set that was
   *  previewed (HEL-406's existing apply endpoint). Nothing is written
   *  until this fires. */
  onAccept: () => void;
  /** Called on reject / close — nothing is written. */
  onReject: () => void;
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

/** Patch Set Review UI (HEL-408) — the mutation analogue of `ProposalReview`.
 *  Lists each edit as a readable summary (HEL-2042): what it is, its name, and the changed fields with before and after
 *  (nested changes by path); the raw before/after JSON sits behind each edit's "Show details". Nothing is written
 *  until Accept, which the caller wires to the patch-set apply endpoint. */
export function PatchSetReview({
  preview,
  nameIndex = EMPTY_NAME_INDEX,
  applying,
  error,
  conflict,
  onRepreview,
  onAccept,
  onReject,
}: PatchSetReviewProps) {
  const edits = preview.edits;

  const footer = (
    <>
      <button
        type="button"
        className="ui-modal-btn ui-modal-btn--secondary"
        onClick={onReject}
        disabled={applying}
      >
        Reject
      </button>
      {conflict ? (
        <button type="button" className="ui-modal-btn ui-modal-btn--primary" onClick={onRepreview}>
          Re-preview
        </button>
      ) : (
        <button
          type="button"
          className="ui-modal-btn ui-modal-btn--primary"
          onClick={onAccept}
          disabled={applying || edits.length === 0}
        >
          {applying ? "Applying…" : "Accept & apply"}
        </button>
      )}
    </>
  );

  return (
    <Modal
      open
      onClose={onReject}
      size="lg"
      title="Review patch set"
      description="Nothing is applied until you accept."
      footer={footer}
      className="patch-set-review"
    >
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
          <InlineError
            variant="banner"
            error={`Nothing was applied: ${staleTargetNames(conflict, nameIndex)} changed since this preview. Re-preview to review the current state.`}
          />
        )}
      </div>
    </Modal>
  );
}
