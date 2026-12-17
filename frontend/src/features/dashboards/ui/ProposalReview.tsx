import { Modal } from "../../../shared/ui/Modal";
import { EMPTY_NAME_INDEX, type NameIndex } from "../../../shared/resourceNames";
import type { DashboardProposal } from "../types/proposal";
import { ProposalReviewBody, type ReviewOutput } from "./ProposalReviewBody";
import { useProposalDraft } from "./useProposalDraft";
import "./ProposalReview.css";

export type { ReviewOutput };

interface ProposalReviewProps {
  proposal: DashboardProposal;
  /** id → Output, for resolving binding names + flagging invalid bindings. */
  outputsById: Record<string, ReviewOutput>;
  /** Whether the workspace's Outputs have loaded. "Bound Output not found" is claimed only once they have
   *  (`succeeded`); while loading or after a failed load an Output reads "Loading…" / "an existing Output". */
  outputsStatus?: "idle" | "loading" | "succeeded" | "failed";
  /** Names for the objects the proposal references; defaults to knowing only `outputsById`. */
  nameIndex?: NameIndex;
  applying: boolean;
  error?: string | null;
  /** Called with the (possibly edited) proposal on accept. */
  onAccept: (edited: DashboardProposal) => void;
  /** Called on reject / close — nothing is written. */
  onReject: () => void;
}

/** Proposal Review UI (HEL-224): the review body (HEL-2043 split it out as `ProposalReviewBody`) in a modal with Reject
 *  and Accept. Renders a proposed dashboard — name + panel list (type / bound Output / field mapping / layout) + a small
 *  preview — and lets the reviewer edit panel titles, remove panels, or reject. Nothing is written until Accept, which
 *  calls the apply-proposal endpoint. */
export function ProposalReview({
  proposal,
  outputsById,
  outputsStatus = "succeeded",
  nameIndex = EMPTY_NAME_INDEX,
  applying,
  error,
  onAccept,
  onReject,
}: ProposalReviewProps) {
  const draft = useProposalDraft(proposal);
  const canAccept = draft.isValid && !applying;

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
      <button
        type="button"
        className="ui-modal-btn ui-modal-btn--primary"
        onClick={() => onAccept(draft.edited)}
        disabled={!canAccept}
      >
        {applying ? "Creating…" : "Accept & create"}
      </button>
    </>
  );

  return (
    <Modal
      open
      onClose={onReject}
      size="lg"
      title="Review dashboard proposal"
      description="Nothing is created until you accept. Edit titles, remove panels, or reject."
      footer={footer}
      className="proposal-review"
    >
      <ProposalReviewBody
        draft={draft}
        outputsById={outputsById}
        outputsStatus={outputsStatus}
        nameIndex={nameIndex}
        error={error}
      />
    </Modal>
  );
}
