import { useNavigate } from "react-router-dom";

import "./ProposalHandoff.css";
import type { AssistantProposalExtraction } from "../proposalExtraction";
import type { PipelineProposal } from "../../pipelines/types/pipelineProposal";
import type { CombinedProposal } from "../../proposals/types/combinedProposal";
import { Columns3 } from "lucide-react";
import { ICON_SIZE } from "../../../shared/ui/iconSize";

interface ProposalHandoffProps {
  extraction: AssistantProposalExtraction & { kind: "pipeline" | "combined" };
}

/** "Proposal ready" card (design.md D4) — offers a "Review proposal" action that navigates to the
 *  review page with `navigate(..., {state: {...}})`. Since HEL-2043 a dashboard or patch-set
 *  proposal is reviewed in the conversation (`ProposalCard`), so only `pipeline` and `combined`
 *  reach this card (HEL-2156 moves them too). */
export function ProposalHandoff({ extraction }: ProposalHandoffProps) {
  const navigate = useNavigate();

  if (extraction.kind === "pipeline") {
    const proposal = extraction.input as PipelineProposal;
    return (
      <div className="proposal-handoff">
        <Columns3 className="proposal-handoff__icon" aria-hidden="true" size={ICON_SIZE.md} />
        <div className="proposal-handoff__body">
          <p className="proposal-handoff__title">Proposal ready</p>
          <p className="proposal-handoff__description">
            {proposal.pipelineName} · {proposal.steps.length} step
            {proposal.steps.length === 1 ? "" : "s"}
          </p>
        </div>
        <button
          type="button"
          className="proposal-handoff__action"
          onClick={() => navigate("/pipeline-proposals/review", { state: { proposal } })}
        >
          Review proposal
        </button>
      </div>
    );
  }

  // extraction.kind === "combined"
  const proposal = extraction.input as CombinedProposal;
  return (
    <div className="proposal-handoff">
      <Columns3 className="proposal-handoff__icon" aria-hidden="true" size={ICON_SIZE.md} />
      <div className="proposal-handoff__body">
        <p className="proposal-handoff__title">Proposal ready</p>
        <p className="proposal-handoff__description">
          {proposal.pipeline.pipelineName} → {proposal.dashboard.dashboardName}
        </p>
      </div>
      <button
        type="button"
        className="proposal-handoff__action"
        onClick={() => navigate("/combined-proposals/review", { state: { proposal } })}
      >
        Review proposal
      </button>
    </div>
  );
}
