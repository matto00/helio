import { useEffect, useRef, type KeyboardEvent, type PointerEvent } from "react";

import { KEY_STEP, KEY_STEP_LARGE, clampSize } from "./paneSeparatorMath";
import "./PaneSeparator.css";

export interface PaneSeparatorProps {
  /** The separator's own orientation: a vertical bar resizes widths, a horizontal bar heights. */
  orientation: "vertical" | "horizontal";
  /** Accessible name, pane-named, e.g. "Resize steps list". */
  label: string;
  /** Id of the pane element this separator sizes. */
  controlsId: string;
  /** The pane's size in CSS px, for `aria-valuenow`. */
  value: number;
  min: number;
  max: number;
  /** The real range maximum (defaults to `max`): what a move is clamped to and what End jumps to. A pane painted
   *  above it (an unsized default) widens `max`, which is only `aria-valuemax`, so the handle reports what is on
   *  screen; such a pane never grows past its painted size and its first shrinking move lands inside the range. */
  rangeMax?: number;
  /** Whether moving the handle right/down grows the pane (1) or shrinks it (-1). */
  direction: 1 | -1;
  /** The pane's current applied or measured size, read when a drag or a key press starts. */
  getStartValue: () => number;
  /** A drag frame: paint `px` without committing. Called at most once per animation frame. */
  onPreview: (px: number) => void;
  /** A finished drag or a key press: keep `px`. */
  onCommit: (px: number) => void;
  /** A cancelled drag: the start size was painted again; drop any painted-only state. */
  onCancel?: () => void;
  /** Double-click: return the pane to its default size. */
  onReset: () => void;
  /** Placement classes of the consumer (the separator itself only styles its hit area and hairline). */
  className?: string;
}

interface Drag {
  startPos: number;
  startValue: number;
  size: number;
  moved: boolean;
  frame: number | null;
}

/** A WAI-ARIA window splitter for a resizable pane (DESIGN.md, "Pipeline detail panes"). The arrow keys along the bar's
 *  axis move the handle 16px (64px with Shift) and commit at once; Home/End jump to the limits. A pointer drag paints
 *  the size through `onPreview`, coalesced to one call per animation frame, and commits once on release, so a drag is
 *  one stored write and never one React render per pointer move. Double-click resets. */
export function PaneSeparator({
  orientation,
  label,
  controlsId,
  value,
  min,
  max,
  rangeMax,
  direction,
  getStartValue,
  onPreview,
  onCommit,
  onCancel,
  onReset,
  className,
}: PaneSeparatorProps) {
  const element = useRef<HTMLDivElement>(null);
  const drag = useRef<Drag | null>(null);
  const vertical = orientation === "vertical";

  useEffect(
    () => () => {
      if (drag.current?.frame != null) window.cancelAnimationFrame(drag.current.frame);
    },
    [],
  );

  const limit = rangeMax ?? max;
  // A move never leaves [min, limit]; the one exception is a pane that STARTS above the limit, which a growing move
  // leaves at its start size (so nothing moves against the pointer) while a shrinking move lands inside the range.
  const clamp = (size: number, start: number) =>
    start > limit && size >= start ? start : clampSize(size, min, limit);
  const position = (event: PointerEvent<HTMLDivElement>) =>
    vertical ? event.clientX : event.clientY;

  function paint(size: number) {
    element.current?.setAttribute("aria-valuenow", String(Math.round(size)));
    onPreview(size);
  }

  function onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    const step = event.shiftKey ? KEY_STEP_LARGE : KEY_STEP;
    const [less, more] = vertical ? ["ArrowLeft", "ArrowRight"] : ["ArrowUp", "ArrowDown"];
    // A pane painted above its range (a CSS floor above the maximum) starts from its painted size: growing keys leave it,
    // shrinking keys land inside the range, so no key ever moves the handle against its arrow or stores a size that
    // is not applied.
    const painted = getStartValue();
    let next: number;
    let along = 0;
    if (event.key === more) along = direction;
    else if (event.key === less) along = -direction;
    if (along !== 0) next = painted + along * step;
    else if (event.key === "Home") next = min;
    else if (event.key === "End") next = limit;
    else return;
    event.preventDefault();
    const size = clamp(next, painted);
    // A key that cannot change the size (already at a limit), or that would move the handle against its arrow, stores
    // nothing: it must not turn a responsive default into a fixed size.
    if (Math.abs(size - painted) < 0.5) return;
    if (along !== 0 && (size - painted) * along < 0) return;
    onCommit(size);
  }

  function onPointerDown(event: PointerEvent<HTMLDivElement>) {
    if (event.button !== 0) return;
    const startValue = getStartValue();
    drag.current = {
      startPos: position(event),
      startValue,
      size: startValue,
      moved: false,
      frame: null,
    };
    event.currentTarget.setPointerCapture?.(event.pointerId);
    event.currentTarget.dataset.dragging = "true";
  }

  function onPointerMove(event: PointerEvent<HTMLDivElement>) {
    const current = drag.current;
    if (current === null) return;
    const offset = position(event) - current.startPos;
    current.size = clamp(current.startValue + direction * offset, current.startValue);
    current.moved = current.moved || offset !== 0;
    if (current.frame !== null) return;
    current.frame = window.requestAnimationFrame(() => {
      current.frame = null;
      paint(current.size);
    });
  }

  function endDrag(event: PointerEvent<HTMLDivElement>, commit: boolean) {
    const current = drag.current;
    if (current === null) return;
    drag.current = null;
    if (current.frame !== null) window.cancelAnimationFrame(current.frame);
    delete event.currentTarget.dataset.dragging;
    event.currentTarget.releasePointerCapture?.(event.pointerId);
    if (!current.moved) return;
    if (commit && current.size !== current.startValue) {
      element.current?.setAttribute("aria-valuenow", String(Math.round(current.size)));
      onCommit(current.size);
      return;
    }
    paint(current.startValue);
    onCancel?.();
  }

  return (
    <div
      ref={element}
      className={`pane-separator pane-separator--${orientation}${className ? ` ${className}` : ""}`}
      role="separator"
      aria-orientation={orientation}
      aria-label={label}
      aria-controls={controlsId}
      aria-valuenow={Math.round(value)}
      aria-valuemin={Math.round(min)}
      aria-valuemax={Math.round(max)}
      tabIndex={0}
      onKeyDown={onKeyDown}
      onPointerDown={onPointerDown}
      onPointerMove={onPointerMove}
      onPointerUp={(event) => endDrag(event, true)}
      onPointerCancel={(event) => endDrag(event, false)}
      onLostPointerCapture={(event) => endDrag(event, false)}
      onDoubleClick={onReset}
    />
  );
}
