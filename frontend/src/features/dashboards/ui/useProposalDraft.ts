import { useMemo, useState } from "react";

import type { DashboardProposal, ProposalPanel } from "../types/proposal";

/** The reviewer's editable copy of a dashboard proposal (HEL-224): its name and panels, with title edits and panel
 *  removals. Shared by the review modal (`ProposalReview`) and the in-conversation card (HEL-2043), which both render
 *  `ProposalReviewBody` over it, so what the reviewer edited is what Accept sends. */
export function useProposalDraft(proposal: DashboardProposal) {
  const [name, setName] = useState(proposal.dashboardName);
  const [panels, setPanels] = useState<ProposalPanel[]>(proposal.panels);

  const updateTitle = (index: number, title: string) =>
    setPanels((prev) => prev.map((p, i) => (i === index ? { ...p, title } : p)));
  const removePanel = (index: number) => setPanels((prev) => prev.filter((_, i) => i !== index));

  /** The proposal as the reviewer left it (appearance forwarded unchanged). */
  const edited = useMemo<DashboardProposal>(
    () => ({
      dashboardName: name.trim(),
      panels,
      ...(proposal.appearance ? { appearance: proposal.appearance } : {}),
    }),
    [name, panels, proposal.appearance],
  );

  return {
    proposal,
    name,
    setName,
    panels,
    updateTitle,
    removePanel,
    edited,
    /** A name and at least one panel are the least a dashboard needs. */
    isValid: name.trim().length > 0 && panels.length > 0,
  };
}

export type ProposalDraft = ReturnType<typeof useProposalDraft>;
