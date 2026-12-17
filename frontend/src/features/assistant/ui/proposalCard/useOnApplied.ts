import { useCallback } from "react";

import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { undoPatchSet } from "../../../patchSets/state/patchSetsSlice";
import { appliedToast } from "../../../patchSets/ui/appliedToast";
import { undoSuccessToast } from "../../../patchSets/ui/undoToast";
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

  return useCallback(
    (outcome: ProposalOutcome) => {
      if (proposal.kind !== "patch" || !outcome.applicationId) return;
      const applicationId = outcome.applicationId;
      const patchSet = proposal.input as PatchSet;
      // `appliedToast` keeps Undo reachable after the reader leaves (`duration: 0`) and offers it only for a patch set the
      // server can undo (HEL-2176); the toast dismisses itself on the Undo click.
      const toastId = pushToast(
        appliedToast(patchSet, () => {
          dispatch(dismissToast(toastId));
          dispatch(undoPatchSet({ applicationId, patchSet }))
            .unwrap()
            .then((undone) => pushToast(undoSuccessToast(undone)))
            .catch((err) =>
              pushToast({
                variant: "error",
                message: typeof err === "string" ? err : "Couldn't undo this change. Try again.",
              }),
            );
        }),
      );
    },
    [dispatch, proposal.input, proposal.kind, pushToast],
  );
}
