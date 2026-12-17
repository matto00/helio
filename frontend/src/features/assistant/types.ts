// TypeScript mirrors of HEL-663's wire shapes (design.md D5/D7) —
// `AssistantConversationProtocol.scala` (summary/detail response bodies) and
// `AssistantConversationRepository`'s repository-internal `ClaudeContentBlock`/
// `ClaudeToolMessage` spray-json format (the transcript blob's own JSON
// shape, discriminated on `blockType`). No backend/schema work in this
// ticket — every field here already exists on the shipped API.
import type { ProposalOutcome } from "./proposalOutcomeTypes";

/** `GET /api/assistant-conversations` list-item shape — deliberately compact,
 * no transcript. */
export interface AssistantConversationSummary {
  id: string;
  title: string;
  pinned: boolean;
  updatedAt: string;
  /** HEL-1755: the stored model id; `null`/absent = none stored (the user's default, else the server default,
   *  applies at send time). */
  model?: string | null;
  /** HEL-1755: the server-resolved model the NEXT turn will use (stored if still selectable, else the user's
   *  default if still selectable, else the server default). The picker shows this; the client never derives it. */
  effectiveModel?: string;
}

/** HEL-1637: why a converse turn ended: a final answer, 3 failed tool calls, the round-trip ceiling, or the
 *  input-token limit. */
export type AssistantStopReason = "final" | "failure_budget" | "hop_ceiling" | "input_budget";

/** `GET /api/assistant-conversations/:id` shape — summary fields plus the
 * full transcript. `hopBudgetExhausted`/`searchedWithNoResults` (HEL-667
 * design.md D1) are ephemeral signals describing the turn that just
 * completed: present only on a `POST /:id/converse` response, always
 * absent (`undefined`) on `GET`. `lastIdempotencyKey` (HEL-698 design.md D5)
 * is, unlike those two, a PERSISTED fact -- the key of the most recent keyed
 * append -- so it's present on both `GET` and converse responses, and is
 * what client-side send reconciliation compares against. */
export interface AssistantConversationDetail extends AssistantConversationSummary {
  transcript: ClaudeToolMessageDto[];
  hopBudgetExhausted?: boolean;
  /** HEL-1637: what ended the just-completed converse turn (converse-only, absent on `GET`). */
  stopReason?: AssistantStopReason;
  /** HEL-1637: the server-composed plain-language message of a non-final stop (converse-only). */
  stopMessage?: string;
  searchedWithNoResults?: boolean;
  lastIdempotencyKey?: string;
  /** HEL-2043: the recorded outcome of every proposal of this conversation that has one (apply, reject or a failed
   *  apply), on every response. Absent on a response from an older server: the client then keeps what it has. */
  proposalOutcomes?: ProposalOutcome[];
}

/** Mirrors `com.helio.infrastructure.ai.ClaudeToolMessage` — one turn of the tool-use-loop
 * conversation. */
export interface ClaudeToolMessageDto {
  role: string;
  content: ClaudeContentBlockDto[];
  /** HEL-1755: on an assistant turn, the model id that answered it (server-stamped; absent on user turns and on
   *  turns saved before the picker existed). */
  model?: string;
}

/** One selectable model of `GET /api/assistant-models` (HEL-1755). */
export interface AssistantModelOption {
  id: string;
  label: string;
  betaWeight: number;
}

/** An id with its catalog label when there is one (a non-catalog server default has none). */
export interface AssistantModelRef {
  id: string;
  label?: string;
}

/** `GET /api/assistant-models`: `defaultModel` is the caller's resolved default for a NEW conversation. */
export interface AssistantModelsResponse {
  models: AssistantModelOption[];
  serverDefault: AssistantModelRef;
  defaultModel: AssistantModelRef;
}

/** Mirrors `com.helio.infrastructure.ai.ClaudeContentBlock`'s discriminated union, using the
 * exact `blockType` discriminator `AssistantConversationRepository`'s
 * hand-written formatter puts on the wire. */
export type ClaudeContentBlockDto =
  | { blockType: "text"; text: string }
  | { blockType: "tool_use"; id: string; name: string; input: unknown }
  | { blockType: "tool_result"; toolUseId: string; content: string; isError: boolean }
  // HEL-2041: Anthropic's server-side web search is persisted as this pair (`AssistantConversationRepository`).
  | { blockType: "server_tool_use"; id: string; name: string; input: unknown }
  | { blockType: "web_search_tool_result"; toolUseId: string; name?: string; result: unknown };

// HEL-665 — narrowed per-variant aliases, shared by MessageTurn/ToolCallIndicator/
// proposalExtraction so every consumer of one block kind uses the same narrowed type.
export type ClaudeTextBlockDto = Extract<ClaudeContentBlockDto, { blockType: "text" }>;
export type ClaudeToolUseBlockDto = Extract<ClaudeContentBlockDto, { blockType: "tool_use" }>;
export type ClaudeToolResultBlockDto = Extract<ClaudeContentBlockDto, { blockType: "tool_result" }>;
export type ClaudeServerToolUseBlockDto = Extract<
  ClaudeContentBlockDto,
  { blockType: "server_tool_use" }
>;
export type ClaudeWebSearchResultBlockDto = Extract<
  ClaudeContentBlockDto,
  { blockType: "web_search_tool_result" }
>;
