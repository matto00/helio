import { useCallback, useRef, useState } from "react";

import { useAppDispatch } from "../../../../hooks/reduxHooks";
import type { NameIndex } from "../../../../shared/resourceNames";
import type { PatchSetStaleRejection } from "../../../patchSets/types/patchSet";
import {
  applyProposalOutcome,
  rejectProposalOutcome,
  type ProposalApplyBody,
  type ProposalDecision,
} from "../../services/proposalOutcomeService";
import { outcomeRecorded } from "../../state/proposalOutcomesSlice";
import type { ProposalOutcome } from "../../proposalOutcomeTypes";
import type { ExtractedProposal } from "../../proposalExtraction";

interface UseProposalActionsArgs {
  conversationId: string;
  proposal: ExtractedProposal;
  /** Called once with the outcome of an apply this tab just made that the server recorded as applied, and the names the
   *  card knew at that moment (client-side only; HEL-2179), when the click supplied them. */
  onApplied?: (outcome: ProposalOutcome, nameIndex?: NameIndex) => void;
}

/** One click, one request (HEL-2043 D8): the apply and reject handlers of the card. A click sends once and holds both
 *  actions until the answer; a second click while it is in flight sends nothing. The answer is mapped to what the card
 *  shows: a recorded or carried outcome goes to the store (the card reads it from there), a 409 `PROPOSAL_REPLACED`
 *  marks the card replaced, a stale patch set is kept for the conflict banner, no response / 503 / 504 switches the card
 *  to `applying` (the poll takes over) and NEVER re-sends. */
export function useProposalActions({
  conversationId,
  proposal,
  onApplied,
}: UseProposalActionsArgs) {
  const dispatch = useAppDispatch();
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [serverReplaced, setServerReplaced] = useState(false);
  const [stale, setStale] = useState<PatchSetStaleRejection | null>(null);
  const inFlight = useRef(false);

  const settle = useCallback(
    (decision: ProposalDecision, applied: boolean, nameIndex?: NameIndex) => {
      const record = (outcome: ProposalOutcome) =>
        dispatch(outcomeRecorded({ conversationId, outcome }));
      switch (decision.kind) {
        case "recorded":
          record(decision.outcome);
          if (applied && decision.outcome.status === "applied") {
            onApplied?.(decision.outcome, nameIndex);
          }
          break;
        case "decided":
          record(decision.outcome);
          break;
        case "replaced":
          setServerReplaced(true);
          break;
        case "stale":
          setStale(decision.rejection);
          break;
        case "no-response":
          // A reject is a conditional insert, safe to send again: say so and keep both actions. Only an apply that
          // may have reached the server switches to applying and polls (and is never re-sent).
          if (!applied) {
            setError("Couldn't reach the server. Try again.");
            break;
          }
          record({
            toolUseId: proposal.toolUseId,
            kind: proposal.kind,
            status: "applying",
            retryable: false,
            links: [],
            notes: [],
            updatedAt: new Date().toISOString(),
          });
          break;
        case "failed":
          setError(decision.message);
          break;
      }
    },
    [conversationId, dispatch, onApplied, proposal.kind, proposal.toolUseId],
  );

  const run = useCallback(
    async (request: () => Promise<ProposalDecision>, applied: boolean, nameIndex?: NameIndex) => {
      if (inFlight.current) return;
      inFlight.current = true;
      setSending(true);
      setError(null);
      setStale(null);
      try {
        settle(await request(), applied, nameIndex);
      } finally {
        inFlight.current = false;
        setSending(false);
      }
    },
    [settle],
  );

  const apply = useCallback(
    (body: ProposalApplyBody, nameIndex?: NameIndex) =>
      run(() => applyProposalOutcome(conversationId, proposal.toolUseId, body), true, nameIndex),
    [conversationId, proposal.toolUseId, run],
  );
  const reject = useCallback(
    () => run(() => rejectProposalOutcome(conversationId, proposal.toolUseId), false),
    [conversationId, proposal.toolUseId, run],
  );

  return { sending, error, serverReplaced, stale, clearStale: () => setStale(null), apply, reject };
}
