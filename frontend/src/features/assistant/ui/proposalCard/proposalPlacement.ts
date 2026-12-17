import type { ExtractedProposal } from "../../proposalExtraction";

export interface PlacedProposal {
  proposal: ExtractedProposal;
  /** True for every proposal but the newest: a later successful proposal replaced it (HEL-2043 D8). */
  replaced: boolean;
}

/** Where each proposal's element goes: keyed by the index of the turn that holds its `tool_use`, in transcript order.
 *  Only the NEWEST proposal of the transcript can ever show actions; the server refuses an older one with
 *  `PROPOSAL_REPLACED`, so the client never offers it. */
export function placeProposals(proposals: ExtractedProposal[]): Map<number, PlacedProposal[]> {
  const placed = new Map<number, PlacedProposal[]>();
  proposals.forEach((proposal, index) => {
    const entry: PlacedProposal = { proposal, replaced: index < proposals.length - 1 };
    const atTurn = placed.get(proposal.turnIndex);
    if (atTurn) atTurn.push(entry);
    else placed.set(proposal.turnIndex, [entry]);
  });
  return placed;
}
