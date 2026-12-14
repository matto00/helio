import type { MouseEvent } from "react";

import "./ConfirmInline.css";

interface ConfirmInlineProps {
  /** Optional confirmation copy shown before the Confirm/Cancel buttons
   *  (e.g. "Delete? 3 panels will lose this binding."). Omit for a bare
   *  confirm/cancel pair with no message, matching the row-level delete
   *  affordance in `AgentMemoryList`. */
  label?: string;
  onConfirm: () => void;
  onCancel: () => void;
  confirmLabel?: string;
  cancelLabel?: string;
  /** Overrides the Confirm button's accessible name (falls back to
   *  `confirmLabel`) — callers with several rows on screen at once (a list
   *  of "Confirm" buttons) need a per-row-unique name for screen readers. */
  confirmAriaLabel?: string;
  cancelAriaLabel?: string;
  className?: string;
  /** When set, Confirm and Cancel ignore the second (and later) click of a multi-click (`event.detail > 1`), the
   *  HEL-1604 pattern. For a confirm that opens under the pointer, where a double-click's second press can land on
   *  it. Keyboard activation (`detail 0`) and a single click still work. Off by default. */
  ignoreRepeatClicks?: boolean;
}

/** Shared inline confirm/cancel affordance for a destructive row/list-level
 *  action (delete, clear all) — this codebase never uses `window.confirm`
 *  (see AgentMemoryList.tsx design note). Extracted from three independent,
 *  byte-identical copies in MetricListTable, AgentMemoryList's per-row
 *  delete, and AgentMemoryList's "Clear all" toolbar (HEL UI-sweep F-069). */
export function ConfirmInline({
  label,
  onConfirm,
  onCancel,
  confirmLabel = "Confirm",
  cancelLabel = "Cancel",
  confirmAriaLabel,
  cancelAriaLabel,
  className,
  ignoreRepeatClicks = false,
}: ConfirmInlineProps) {
  const guarded = (handler: () => void) => (event: MouseEvent<HTMLButtonElement>) => {
    if (ignoreRepeatClicks && event.detail > 1) return;
    handler();
  };
  const classes = ["ui-confirm-inline", className ?? null].filter(Boolean).join(" ");
  return (
    <div className={classes}>
      {label !== undefined && <span className="ui-confirm-inline__label">{label}</span>}
      {/* HEL-2054: the pair is one flex item, so a narrow row wraps it below the prompt as a unit and never squeezes
          a button label onto several lines. */}
      <div className="ui-confirm-inline__actions">
        <button
          type="button"
          className="ui-confirm-inline__confirm-btn"
          aria-label={confirmAriaLabel}
          onClick={guarded(onConfirm)}
        >
          {confirmLabel}
        </button>
        <button
          type="button"
          className="ui-confirm-inline__cancel-btn"
          aria-label={cancelAriaLabel}
          onClick={guarded(onCancel)}
        >
          {cancelLabel}
        </button>
      </div>
    </div>
  );
}
