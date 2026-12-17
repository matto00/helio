import type {
  ProposalOutcome,
  ProposalOutcomeKind,
  ProposalOutcomeLink,
  ProposalOutcomeStatus,
} from "./proposalOutcomeTypes";

// HEL-2043: decodes the outcome objects of the apply/reject responses and of `proposalOutcomes` on a conversation. The
// server's body is trusted for its shape (the seam fixtures pin it); this only drops an entry that is not an outcome at
// all, so one odd row never breaks a conversation.

const KINDS: readonly string[] = ["dashboard", "pipeline", "combined", "patch"];
const STATUSES: readonly string[] = ["applying", "applied", "rejected", "failed", "interrupted"];
const LINK_KINDS: readonly string[] = ["dashboard", "pipeline", "dataSource"];

const isRecord = (value: unknown): value is Record<string, unknown> =>
  typeof value === "object" && value !== null && !Array.isArray(value);

function parseLink(value: unknown): ProposalOutcomeLink | null {
  if (!isRecord(value)) return null;
  const { kind, id, name } = value;
  if (typeof kind !== "string" || !LINK_KINDS.includes(kind)) return null;
  if (typeof id !== "string" || typeof name !== "string") return null;
  return { kind: kind as ProposalOutcomeLink["kind"], id, name };
}

export function parseProposalOutcome(value: unknown): ProposalOutcome | null {
  if (!isRecord(value)) return null;
  const { toolUseId, kind, status, retryable, reason, links, notes, applicationId, updatedAt } =
    value;
  if (typeof toolUseId !== "string" || toolUseId === "") return null;
  if (typeof kind !== "string" || !KINDS.includes(kind)) return null;
  if (typeof status !== "string" || !STATUSES.includes(status)) return null;
  return {
    toolUseId,
    kind: kind as ProposalOutcomeKind,
    status: status as ProposalOutcomeStatus,
    retryable: retryable === true,
    ...(typeof reason === "string" ? { reason } : {}),
    links: Array.isArray(links)
      ? links.map(parseLink).filter((l): l is ProposalOutcomeLink => l !== null)
      : [],
    notes: Array.isArray(notes) ? notes.filter((n): n is string => typeof n === "string") : [],
    ...(typeof applicationId === "string" ? { applicationId } : {}),
    updatedAt: typeof updatedAt === "string" ? updatedAt : "",
  };
}

export function parseProposalOutcomes(value: unknown): ProposalOutcome[] {
  if (!Array.isArray(value)) return [];
  return value.map(parseProposalOutcome).filter((o): o is ProposalOutcome => o !== null);
}
