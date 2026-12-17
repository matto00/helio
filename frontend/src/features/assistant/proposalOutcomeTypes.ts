// HEL-2043: the recorded outcome of one assistant proposal, mirroring
// schemas/assistant/assistant-proposal-outcome.schema.json (`ProposalOutcomeResponse`). Keyed by the `tool_use` id of the
// `propose_*` call. `interrupted` is derived by the server at read time (an `applying` row older than 30 minutes).

export type ProposalOutcomeKind = "dashboard" | "pipeline" | "combined" | "patch";

export type ProposalOutcomeStatus = "applying" | "applied" | "rejected" | "failed" | "interrupted";

/** Something an applied proposal changed that has a page. */
export interface ProposalOutcomeLink {
  kind: "dashboard" | "pipeline" | "dataSource";
  id: string;
  name: string;
}

export interface ProposalOutcome {
  toolUseId: string;
  kind: ProposalOutcomeKind;
  status: ProposalOutcomeStatus;
  /** True only for a failed outcome that wrote nothing, so apply may be retried. */
  retryable: boolean;
  reason?: string;
  links: ProposalOutcomeLink[];
  /** Changes that have no page ("Deleted pipeline Old feed"). */
  notes: string[];
  /** Patch kind: the patch-set application id, for undo. */
  applicationId?: string;
  updatedAt: string;
}
