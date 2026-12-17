import type { ReactNode } from "react";

import { ProposalReviewBody } from "../../../dashboards/ui/ProposalReviewBody";
import { useDashboardProposalReviewData } from "../../../dashboards/ui/useDashboardProposalReviewData";
import { useProposalDraft } from "../../../dashboards/ui/useProposalDraft";
import type { DashboardProposal } from "../../../dashboards/types/proposal";
import type { useProposalActions } from "./useProposalActions";
import { ProposalFrame } from "./ProposalFrame";

interface DashboardCardBodyProps {
  input: DashboardProposal;
  actions: ReturnType<typeof useProposalActions>;
  failure?: ReactNode;
}

/** An undecided (or retryable) dashboard proposal: the editable review inline, Apply sending the reviewer's copy. */
export function DashboardCardBody({ input, actions, failure }: DashboardCardBodyProps) {
  const draft = useProposalDraft(input);
  const data = useDashboardProposalReviewData(input);
  const buttons = (
    <>
      <button
        type="button"
        className="ui-modal-btn ui-modal-btn--secondary"
        onClick={() => void actions.reject()}
        disabled={actions.sending}
      >
        Reject
      </button>
      <button
        type="button"
        className="ui-modal-btn ui-modal-btn--primary"
        onClick={() => void actions.apply({ proposal: draft.edited })}
        disabled={actions.sending || !draft.isValid}
      >
        Apply
      </button>
    </>
  );
  return (
    <ProposalFrame
      fullSizeTitle="Review dashboard proposal"
      failure={failure}
      error={actions.error}
      actions={buttons}
      body={
        <ProposalReviewBody
          draft={draft}
          outputsById={data.outputsById}
          outputsStatus={data.outputsStatus}
          nameIndex={data.nameIndex}
        />
      }
    />
  );
}
