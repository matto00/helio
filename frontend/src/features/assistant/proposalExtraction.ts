import type { ClaudeToolMessageDto, ClaudeToolResultBlockDto } from "./types";

export type AssistantProposalKind = "dashboard" | "pipeline" | "combined" | "patch";

const KIND_BY_TOOL_NAME: Record<string, AssistantProposalKind> = {
  propose_dashboard: "dashboard",
  propose_pipeline: "pipeline",
  propose_combined: "combined",
  propose_patch_set: "patch",
};

export interface AssistantProposalExtraction {
  kind: AssistantProposalKind;
  /** The originating `tool_use` block's `input` — the exact arguments Claude sent for the
   *  `propose_*` call, already a parsed value (not a JSON string; `AssistantConversationRepository`
   *  puts `ToolUse.input` on the wire as an embedded JSON value, never a string).
   *
   *  Deliberately sourced from `tool_use.input`, NOT the paired `tool_result.content` design.md D4
   *  originally described: `AssistantToolExecutor.executeProposePatchSet` (backend) returns the
   *  *preview* (`PatchSetPreviewResponse`, shape `{edits: EditPreview[]}`) as the tool result body,
   *  not the original `PatchSet` (`{summary?, edits: Edit[]}`) — confirmed by reading
   *  `AssistantToolExecutor.scala` and `PatchSetPreviewProtocol.scala` directly. Parsing the
   *  `tool_result` as a `PatchSet` for `kind === "patch"` would silently produce an object whose
   *  `edits` entries lack `target`/`op`/`patch`, breaking `PatchSetReviewPage`. `tool_use.input` is
   *  what the executor actually decodes AS the propose_* tool's declared shape before validating —
   *  reliable for every kind (the other three tools' results happen to mirror their input via
   *  `.toJson`, so behavior for `dashboard`/`pipeline`/`combined` is unchanged; sourcing uniformly
   *  from `input` avoids the `patch`-only asymmetry rather than special-casing it). */
  input: unknown;
}

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** HEL-1522: a patch set's `proposalId` is server-minted and travels in the persisted `propose_patch_set` tool
 *  result (the review hand-off reads `tool_use.input`, which the model wrote). Whatever `proposalId` the model put in
 *  the input is discarded; the one from the paired result replaces it, only when it is a UUID. */
function withMintedProposalId(input: unknown, result: ClaudeToolResultBlockDto): unknown {
  if (typeof input !== "object" || input === null || Array.isArray(input)) return input;
  const { proposalId: _modelWritten, ...rest } = input as Record<string, unknown>;
  void _modelWritten;
  let minted: unknown;
  try {
    minted = (JSON.parse(result.content) as { proposalId?: unknown } | null)?.proposalId;
  } catch {
    minted = undefined;
  }
  return typeof minted === "string" && UUID_RE.test(minted)
    ? { ...rest, proposalId: minted }
    : rest;
}

/** One successful `propose_*` call of a transcript (HEL-2043 D8): the extraction plus the `tool_use` id the server
 *  records its outcome under and the index of the turn that holds the call (the card is placed after that turn). */
export interface ExtractedProposal extends AssistantProposalExtraction {
  toolUseId: string;
  turnIndex: number;
}

/** Pure function (no I/O, design.md D4): EVERY successful `propose_*` call, in transcript order; the LAST one is the
 *  user's current intent after a revise-and-propose-again. A call whose paired `tool_result` is missing or
 *  `isError: true` is not a proposal. An id that appears on more than one `tool_use` or on more than one `tool_result`
 *  is never a proposal (only a user-appended transcript can repeat one; the backend answers 404 for it), so it is
 *  skipped here too. */
export function extractProposals(transcript: ClaudeToolMessageDto[]): ExtractedProposal[] {
  const resultsByToolUseId = new Map<string, ClaudeToolResultBlockDto>();
  const repeatedResults = new Set<string>();
  const useCounts = new Map<string, number>();
  for (const turn of transcript) {
    for (const block of turn.content) {
      if (block.blockType === "tool_result") {
        if (resultsByToolUseId.has(block.toolUseId)) repeatedResults.add(block.toolUseId);
        resultsByToolUseId.set(block.toolUseId, block);
      } else if (block.blockType === "tool_use") {
        useCounts.set(block.id, (useCounts.get(block.id) ?? 0) + 1);
      }
    }
  }

  const found: ExtractedProposal[] = [];
  transcript.forEach((turn, turnIndex) => {
    for (const block of turn.content) {
      if (block.blockType !== "tool_use") continue;
      const kind = KIND_BY_TOOL_NAME[block.name];
      if (kind === undefined) continue;
      if ((useCounts.get(block.id) ?? 0) > 1 || repeatedResults.has(block.id)) continue;
      const result = resultsByToolUseId.get(block.id);
      if (result === undefined || result.isError) continue;
      found.push({
        toolUseId: block.id,
        turnIndex,
        kind,
        input: kind === "patch" ? withMintedProposalId(block.input, result) : block.input,
      });
    }
  });
  return found;
}
