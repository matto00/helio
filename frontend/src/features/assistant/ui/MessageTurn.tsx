import type { NameIndex } from "../../../shared/resourceNames";
import { AssistantMarkdown } from "./AssistantMarkdown";
import "./MessageTurn.css";

interface MessageTurnProps {
  /** `ClaudeToolMessageDto.role` — anything other than `"user"` renders with the assistant
   *  treatment (mirrors `AuthoringChatDrawer`'s own `role === "user" ? "You" : "Assistant"` label
   *  logic; the backend only ever emits `"user"`/`"assistant"`). */
  role: string;
  text: string;
  /** HEL-667 design.md D5 — true only for the MOST RECENTLY completed assistant turn, when the
   *  converse response's `hopBudgetExhausted` field is `true`: renders a distinct "couldn't finish
   *  in time" treatment. Driven by this explicit boolean alone, never inferred from `text` content.
   *  Defaults `false` so every pre-existing/historical turn is unaffected. */
  hopBudgetExhausted?: boolean;
  /** HEL-1637: why the most recent turn stopped early (`failure_budget` or `input_budget`); renders a note. Only the
   *  explicit value decides, never the text. */
  stopReason?: "failure_budget" | "input_budget";
  /** HEL-667 design.md D5 — true only for the most recently completed assistant turn, when the
   *  converse response's `searchedWithNoResults` field is `true`: renders a distinct "asking a
   *  follow-up" treatment. Same explicit-boolean-only discipline as `hopBudgetExhausted`. */
  searchedWithNoResults?: boolean;
  /** HEL-1755: the muted label of the model that answered (catalog label, else the raw id). Passed only on the last
   *  text bubble of an answer group; omitted renders nothing. */
  modelLabel?: string;
  /** HEL-2041: the names of the objects the conversation has seen; known ids in an assistant reply are shown by name. */
  nameIndex?: NameIndex;
}

/** One text content block rendered as a role-differentiated bubble (design.md D1) — a real gap the
 *  old `AuthoringChatDrawer` never had (its `.authoring-drawer__turn` uses one flat card style for
 *  both roles). `ActiveConversationPanel` renders one `MessageTurn` per `text` content block (in
 *  transcript order); a turn's `tool_use` blocks render as sibling `ToolCallIndicator` rows instead
 *  of nesting inside this bubble, keeping each component's own DESIGN.md recipe (bubble vs. pill)
 *  visually distinct.
 *
 *  `hopBudgetExhausted`/`searchedWithNoResults` (HEL-667 design.md D5) decorate the SAME bubble
 *  rather than adding a separate element — `ActiveConversationPanel` is responsible for only ever
 *  passing `true` for the turn these signals actually describe (the one the just-completed
 *  converse call produced), including synthesizing a standalone `hopBudgetExhausted` bubble when
 *  the hop-cap-exhausted turn has no trailing text block of its own to decorate. */
export function MessageTurn({
  role,
  text,
  hopBudgetExhausted = false,
  stopReason,
  searchedWithNoResults = false,
  modelLabel,
  nameIndex,
}: MessageTurnProps) {
  const roleClass = role === "user" ? "message-turn--user" : "message-turn--assistant";
  const stopNote =
    stopReason === "failure_budget"
      ? "Stopped after repeated errors"
      : stopReason === "input_budget"
        ? "Stopped: conversation too long"
        : null;
  const outcomeClass =
    hopBudgetExhausted || stopNote !== null
      ? " message-turn--hop-budget-exhausted"
      : searchedWithNoResults
        ? " message-turn--searched-no-results"
        : "";

  return (
    <div className={`message-turn ${roleClass}${outcomeClass}`}>
      <span className="message-turn__role eyebrow">{role === "user" ? "You" : "Assistant"}</span>
      {hopBudgetExhausted && (
        <span className="message-turn__outcome-note">{"Couldn't finish in one go"}</span>
      )}
      {stopNote !== null && <span className="message-turn__outcome-note">{stopNote}</span>}
      {searchedWithNoResults && (
        <span className="message-turn__outcome-note">Asking a follow-up</span>
      )}
      {role === "user" ? (
        <p className="message-turn__text">{text}</p>
      ) : (
        <div className="message-turn__text">
          <AssistantMarkdown text={text} index={nameIndex} />
        </div>
      )}
      {modelLabel !== undefined && (
        <span className="message-turn__model" data-testid="message-turn-model">
          {modelLabel}
        </span>
      )}
    </div>
  );
}
