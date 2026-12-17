import { isAxiosError } from "axios";

import { httpClient } from "../../../services/httpClient";
import { invalidateAll } from "../../panels/state/outputFreshness";
import type { DashboardProposal } from "../../dashboards/types/proposal";
import {
  isPatchSetStale,
  type PatchSet,
  type PatchSetStaleRejection,
} from "../../patchSets/types/patchSet";
import type { ProposalOutcome } from "../proposalOutcomeTypes";
import { parseProposalOutcome } from "../proposalOutcomeWire";

// HEL-2043: `POST /api/assistant-conversations/:id/proposals/:toolUseId/{apply,reject}`. The server records the outcome
// exactly once; this maps every answer to one `ProposalDecision` the card renders:
//   200 {outcome}                              -> recorded
//   409 PROPOSAL_ALREADY_DECIDED {outcome}     -> decided (render that outcome)
//   409 PROPOSAL_REPLACED                      -> replaced
//   409 PATCH_SET_STALE {staleTargets}         -> stale (nothing recorded)
//   no response, 503, 504                      -> no-response (poll; NEVER re-send)
//   anything else                              -> failed {message}

// eslint-disable-next-line no-restricted-syntax -- HEL-2117: passed to httpClient (axios applies the baseURL)
const BASE_PATH = "/api/assistant-conversations";

export type ProposalApplyBody = { proposal: DashboardProposal } | { patchSet: PatchSet };

export type ProposalDecision =
  | { kind: "recorded"; outcome: ProposalOutcome }
  | { kind: "decided"; outcome: ProposalOutcome }
  | { kind: "replaced" }
  | { kind: "stale"; rejection: PatchSetStaleRejection }
  | { kind: "no-response" }
  | { kind: "failed"; message: string };

const isRecord = (value: unknown): value is Record<string, unknown> =>
  typeof value === "object" && value !== null && !Array.isArray(value);

function decodeError(err: unknown): ProposalDecision {
  if (!isAxiosError(err) || err.response === undefined) return { kind: "no-response" };
  const { status, data } = err.response;
  if (status === 503 || status === 504) return { kind: "no-response" };
  if (status === 409 && isRecord(data)) {
    if (data.code === "PROPOSAL_REPLACED") return { kind: "replaced" };
    if (data.code === "PROPOSAL_ALREADY_DECIDED") {
      const outcome = parseProposalOutcome(data.outcome);
      if (outcome) return { kind: "decided", outcome };
    }
    if (isPatchSetStale(data)) return { kind: "stale", rejection: data };
  }
  const message = isRecord(data) && typeof data.message === "string" ? data.message : undefined;
  return { kind: "failed", message: message ?? "Something went wrong. Try again." };
}

/** The transcript is user-writable, so a tool_use id may hold `/` or `?`: it is encoded so it can only be one segment. */
function proposalPath(
  conversationId: string,
  toolUseId: string,
  action: "apply" | "reject",
): string {
  return `${BASE_PATH}/${conversationId}/proposals/${encodeURIComponent(toolUseId)}/${action}`;
}

async function post(path: string, body?: unknown): Promise<ProposalDecision> {
  try {
    const response = await httpClient.post<{ outcome?: unknown }>(path, body);
    const outcome = parseProposalOutcome(response.data?.outcome);
    return outcome
      ? { kind: "recorded", outcome }
      : { kind: "failed", message: "Something went wrong. Try again." };
  } catch (err: unknown) {
    return decodeError(err);
  }
}

export async function applyProposalOutcome(
  conversationId: string,
  toolUseId: string,
  body: ProposalApplyBody,
): Promise<ProposalDecision> {
  const decision = await post(proposalPath(conversationId, toolUseId, "apply"), body);
  if (decision.kind === "recorded") invalidateAll();
  return decision;
}

export function rejectProposalOutcome(
  conversationId: string,
  toolUseId: string,
): Promise<ProposalDecision> {
  return post(proposalPath(conversationId, toolUseId, "reject"));
}
