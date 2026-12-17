import "./AiNotice.css";

/** HEL-1875 -- the one wording for telling a user they are dealing with an AI. No other file writes its own AI-disclosure
 *  text: import these constants (tests do too). */
export const AI_CONVERSATION_NOTICE =
  "You're talking to an AI assistant. Its replies are AI-generated and can be wrong, so check them before you rely on them.";
export const AI_GENERATED_LABEL = "AI-generated";
/** For the AI pipeline step editors, where a bare label would not say what is AI-generated. */
export const AI_STEP_RESULT_NOTE = "Each row's result is AI-generated.";

interface AiNoticeProps {
  /** `conversation`: the sentence, once at the start of a conversation. `label`: the short text beside AI output. */
  variant: "conversation" | "label";
  className?: string;
}

/** Plain visible text in reading order: never a tooltip, `title`, `aria-hidden` or screen-reader-only text. */
export function AiNotice({ variant, className }: AiNoticeProps) {
  const classes = ["ui-ai-notice", `ui-ai-notice--${variant}`, className].filter(Boolean).join(" ");
  if (variant === "conversation") {
    return <p className={classes}>{AI_CONVERSATION_NOTICE}</p>;
  }
  return <span className={classes}>{AI_GENERATED_LABEL}</span>;
}
