import { useAppSelector } from "../../../../hooks/reduxHooks";
import type { DashboardProposal } from "../../../dashboards/types/proposal";
import type { PatchSet } from "../../../patchSets/types/patchSet";
import type { ExtractedProposal } from "../../proposalExtraction";
import { selectProposalOutcomes } from "../../state/proposalOutcomesSlice";
import { DashboardCardBody } from "./DashboardCardBody";
import { OutcomeView } from "./OutcomeView";
import { PatchCardBody } from "./PatchCardBody";
import { useApplyingPoll } from "./useApplyingPoll";
import { useOnApplied } from "./useOnApplied";
import { useProposalActions } from "./useProposalActions";
import "./ProposalCard.css";

interface ProposalCardProps {
  conversationId: string;
  proposal: ExtractedProposal;
  /** A later proposal replaced this one: no actions, the recorded text only (HEL-2043 D8). */
  replaced: boolean;
}

/** One dashboard or patch-set proposal in the conversation (HEL-2043 D8): reviewed, applied and rejected here, with the
 *  server's recorded outcome as the single source of what the card shows, so a reload shows the same thing. Pipeline and
 *  combined proposals keep the hand-off card (HEL-2156). */
export function ProposalCard({ conversationId, proposal, replaced }: ProposalCardProps) {
  const outcome = useAppSelector(
    (state) => selectProposalOutcomes(state, conversationId)[proposal.toolUseId],
  );
  const onApplied = useOnApplied(proposal);
  const actions = useProposalActions({ conversationId, proposal, onApplied });
  const isApplying = outcome?.status === "applying";
  const { stalled, checkAgain } = useApplyingPoll(conversationId, proposal.toolUseId, isApplying);

  const isReplaced = replaced || actions.serverReplaced;
  const retryable = outcome?.status === "failed" && outcome.retryable;
  const actionable = !isReplaced && (outcome === undefined || retryable);
  const label = proposal.kind === "patch" ? "Proposed changes" : "Dashboard proposal";

  const recorded = outcome ? (
    <OutcomeView
      outcome={outcome}
      input={proposal.input}
      stalled={stalled}
      onCheckAgain={checkAgain}
    />
  ) : null;

  return (
    <section
      className="proposal-card"
      role="group"
      aria-label={label}
      aria-busy={isApplying ? true : undefined}
    >
      <p className="proposal-card__title">{label}</p>
      <div aria-live="polite">
        {isReplaced && <p className="proposal-card__status">Replaced by a later proposal</p>}
        {!actionable && recorded}
      </div>
      {actionable &&
        (proposal.kind === "patch" ? (
          <PatchCardBody
            // A recorded failure remounts the body so the retry previews again (fresh fingerprints).
            key={outcome?.updatedAt ?? "undecided"}
            input={proposal.input as PatchSet}
            actions={actions}
            failure={recorded}
            recordedReason={outcome?.reason}
          />
        ) : (
          <DashboardCardBody
            input={proposal.input as DashboardProposal}
            actions={actions}
            failure={recorded}
          />
        ))}
    </section>
  );
}
