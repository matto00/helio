import { useCallback } from "react";

import { useAppDispatch, useAppSelector } from "../../../../hooks/reduxHooks";
import {
  EMPTY_NAME_INDEX,
  mergeNameIndexes,
  type NameIndex,
} from "../../../../shared/resourceNames";
import { selectStoreNameIndex } from "../../../../shared/resourceNames/storeNameIndex";
import { undoPatchSet } from "../../../patchSets/state/patchSetsSlice";
import { appliedToast } from "../../../patchSets/ui/appliedToast";
import { undoResultToast } from "../../../patchSets/ui/undoToast";
import type { PatchSet } from "../../../patchSets/types/patchSet";
import { useToast } from "../../../toasts/hooks/useToast";
import { dismissToast } from "../../../toasts/state/toastsSlice";
import type { ExtractedProposal } from "../../proposalExtraction";
import type { ProposalOutcome } from "../../proposalOutcomeTypes";

/** The "Applied." toast with Undo for an apply made by THIS tab's click that the server recorded as a journaled patch
 *  set (HEL-2043): shown once, now, never on a reload and never for an outcome that arrived from another tab. The store
 *  refresh an applied outcome needs is `useRefreshOnApplied`, which runs for every way an outcome becomes applied. */
export function useOnApplied(proposal: ExtractedProposal) {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();
  const storeIndex = useAppSelector(selectStoreNameIndex);

  return useCallback(
    (outcome: ProposalOutcome, cardIndex?: NameIndex) => {
      if (proposal.kind !== "patch" || !outcome.applicationId) return;
      const applicationId = outcome.applicationId;
      const patchSet = proposal.input as PatchSet;
      // The card's index (patch + preview + store, captured at the Apply click) names panels and steps the store does
      // not hold; without it the store alone, then a type phrase, still never an id (HEL-2179).
      const nameIndex = mergeNameIndexes(cardIndex ?? EMPTY_NAME_INDEX, storeIndex);
      // `appliedToast` keeps Undo reachable after the reader leaves (`duration: 0`) and offers it only for a patch set the
      // server can undo (HEL-2176); the toast dismisses itself on the Undo click.
      const toastId = pushToast(
        appliedToast(patchSet, () => {
          dispatch(dismissToast(toastId));
          dispatch(undoPatchSet({ applicationId, patchSet }))
            .unwrap()
            .then((undone) => pushToast(undoResultToast(undone, patchSet, nameIndex)))
            .catch((err) =>
              pushToast({
                variant: "error",
                message: typeof err === "string" ? err : "Couldn't undo this change. Try again.",
              }),
            );
        }),
      );
    },
    [dispatch, proposal.input, proposal.kind, pushToast, storeIndex],
  );
}
