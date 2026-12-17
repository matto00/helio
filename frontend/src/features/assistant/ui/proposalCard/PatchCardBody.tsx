import { useMemo, type ReactNode } from "react";

import { useAppSelector } from "../../../../hooks/reduxHooks";
import {
  createNameIndex,
  entriesFromPatchSet,
  mergeNameIndexes,
} from "../../../../shared/resourceNames";
import { selectStoreNameIndex } from "../../../../shared/resourceNames/storeNameIndex";
import type { PatchSet } from "../../../patchSets/types/patchSet";
import { PatchSetReviewBody, staleConflictMessage } from "../../../patchSets/ui/PatchSetReviewBody";
import { stampFingerprints } from "../../../patchSets/ui/stampFingerprints";
import { usePatchSetPreview } from "../../../patchSets/ui/usePatchSetPreview";
import { readableReason } from "./reasonText";
import type { useProposalActions } from "./useProposalActions";
import { ProposalFrame } from "./ProposalFrame";

interface PatchCardBodyProps {
  input: PatchSet;
  actions: ReturnType<typeof useProposalActions>;
  failure?: ReactNode;
  /** The recorded failure's reason, so a preview that fails for the same reason does not say it twice. */
  recordedReason?: string;
}

/** An undecided (or retryable) patch set. It is previewed when the card mounts (a retry therefore re-previews, and the
 *  card is remounted when a failure is recorded), and Apply sends the patch set stamped with that preview's
 *  fingerprints. A failed preview shows its error with Reject still available and sends nothing. */
export function PatchCardBody({ input, actions, failure, recordedReason }: PatchCardBodyProps) {
  const { preview, previewError, repreview } = usePatchSetPreview(input);
  const storeIndex = useAppSelector(selectStoreNameIndex);
  const nameIndex = useMemo(
    () => mergeNameIndexes(createNameIndex(entriesFromPatchSet(input, preview)), storeIndex),
    [input, preview, storeIndex],
  );

  const reject = (
    <button
      type="button"
      className="ui-modal-btn ui-modal-btn--secondary"
      onClick={() => void actions.reject()}
      disabled={actions.sending}
    >
      Reject
    </button>
  );
  const primary = actions.stale ? (
    <button
      type="button"
      className="ui-modal-btn ui-modal-btn--primary"
      onClick={() => {
        actions.clearStale();
        repreview();
      }}
    >
      Re-preview
    </button>
  ) : preview ? (
    <button
      type="button"
      className="ui-modal-btn ui-modal-btn--primary"
      onClick={() => void actions.apply({ patchSet: stampFingerprints(input, preview) }, nameIndex)}
      disabled={actions.sending || preview.edits.length === 0}
    >
      Apply
    </button>
  ) : null;

  const body = preview ? (
    <PatchSetReviewBody preview={preview} nameIndex={nameIndex} />
  ) : previewError ? (
    <p className="proposal-card__preview-error">
      {readableReason(previewError) === readableReason(recordedReason ?? "")
        ? "Couldn't preview these changes."
        : `Couldn't preview these changes. ${readableReason(previewError)}`}
    </p>
  ) : (
    <p className="proposal-card__hint">Loading the changes…</p>
  );

  return (
    <ProposalFrame
      fullSizeTitle="Review proposed changes"
      failure={failure}
      error={
        actions.error ?? (actions.stale ? staleConflictMessage(actions.stale, nameIndex) : null)
      }
      actions={
        <>
          {reject}
          {primary}
        </>
      }
      body={body}
    />
  );
}
