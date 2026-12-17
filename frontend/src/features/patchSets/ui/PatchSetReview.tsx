import { Modal } from "../../../shared/ui/Modal";
import { EMPTY_NAME_INDEX, type NameIndex } from "../../../shared/resourceNames";
import type { PatchSetPreviewResponse, PatchSetStaleRejection } from "../types/patchSet";
import { PatchSetReviewBody } from "./PatchSetReviewBody";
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

/** Patch Set Review UI (HEL-408) — the mutation analogue of `ProposalReview`: `PatchSetReviewBody` (HEL-2043 split it
 *  out) in a modal with Reject and Accept. Nothing is written until Accept, which the caller wires to the patch-set
 *  apply endpoint. */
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
          disabled={applying || preview.edits.length === 0}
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
      <PatchSetReviewBody
        preview={preview}
        nameIndex={nameIndex}
        error={error}
        conflict={conflict}
      />
    </Modal>
  );
}
