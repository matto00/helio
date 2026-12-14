import { useId, useState } from "react";

import "./ToolCallIndicator.css";
import type {
  ClaudeServerToolUseBlockDto,
  ClaudeToolResultBlockDto,
  ClaudeToolUseBlockDto,
  ClaudeWebSearchResultBlockDto,
} from "../types";
import { CircleAlert, ChevronDown, ChevronRight, Wrench } from "lucide-react";
import { ICON_SIZE } from "../../../shared/ui/iconSize";
import { EMPTY_NAME_INDEX, redactSecrets, type NameIndex } from "../../../shared/resourceNames";
import { describeToolStep, webSearchStepResult, type ToolStepResult } from "../toolStepSentence";

interface ToolCallIndicatorProps {
  toolUse: ClaudeToolUseBlockDto | ClaudeServerToolUseBlockDto;
  /** The paired result (matched by `toolUseId`), or `null` when no matching result exists anywhere in the persisted
   *  transcript (HEL-667 design.md D5) — since `POST /:id/converse` is buffered (not streamed), the transcript is never
   *  rendered mid-flight, so `null` always means this call was CUT SHORT (the hop-cap-exhausted case: Claude requested
   *  a tool call the loop never executed), never "still in progress". */
  result: ClaudeToolResultBlockDto | ClaudeWebSearchResultBlockDto | null;
  /** Names for the objects the step touched (HEL-2041); without one the sentence names kinds only. */
  index?: NameIndex;
}

function stepResult(
  result: ClaudeToolResultBlockDto | ClaudeWebSearchResultBlockDto | null,
): ToolStepResult | null {
  if (result === null) return null;
  return result.blockType === "web_search_tool_result" ? webSearchStepResult(result) : result;
}

/** Pretty text for the Details view: JSON re-indented with secrets redacted, anything else as it is. */
function detailText(raw: unknown): string {
  return JSON.stringify(redactSecrets(raw ?? null), null, 2);
}

function resultText(result: ToolStepResult): string {
  try {
    return detailText(JSON.parse(result.content));
  } catch {
    return result.content;
  }
}

/** One row per tool step (HEL-2041): a plain sentence by default, and a Details toggle revealing the raw input and
 *  result (secrets redacted). The Details region is not mounted while closed, so the default view holds no input or
 *  result text at all. */
export function ToolCallIndicator({
  toolUse,
  result,
  index = EMPTY_NAME_INDEX,
}: ToolCallIndicatorProps) {
  const [expanded, setExpanded] = useState(false);
  const regionId = useId();
  const sentenceId = useId();
  const inputLabelId = useId();
  const resultLabelId = useId();
  const step = stepResult(result);
  const { sentence, status } = describeToolStep(toolUse, step, index);

  const modifierClass =
    status === "failed"
      ? " tool-call-indicator--error"
      : status === "cutShort"
        ? " tool-call-indicator--cut-short"
        : "";
  const RowIcon = status === "done" ? Wrench : CircleAlert;
  const ToggleIcon = expanded ? ChevronDown : ChevronRight;

  return (
    <div className={`tool-call-indicator${modifierClass}`}>
      <div className="tool-call-indicator__row">
        <RowIcon className="tool-call-indicator__icon" aria-hidden="true" size={ICON_SIZE.sm} />
        <span id={sentenceId} className="tool-call-indicator__label">
          {sentence}
        </span>
      </div>
      {status === "cutShort" && (
        <span className="tool-call-indicator__cut-short-note">
          Cut short — ran out of tool-call budget before this finished
        </span>
      )}
      <button
        type="button"
        className="tool-call-indicator__toggle"
        onClick={() => setExpanded((current) => !current)}
        aria-expanded={expanded}
        aria-controls={regionId}
        aria-describedby={sentenceId}
      >
        <ToggleIcon aria-hidden="true" size={ICON_SIZE.sm} />
        Details
      </button>
      {expanded && (
        <div id={regionId} className="tool-call-indicator__details">
          <span id={inputLabelId} className="tool-call-indicator__detail-label">
            Input
          </span>
          <pre aria-labelledby={inputLabelId} className="tool-call-indicator__detail">
            {detailText(toolUse.input)}
          </pre>
          {step !== null && (
            <>
              <span id={resultLabelId} className="tool-call-indicator__detail-label">
                Result
              </span>
              <pre aria-labelledby={resultLabelId} className="tool-call-indicator__detail">
                {resultText(step)}
              </pre>
            </>
          )}
        </div>
      )}
    </div>
  );
}
