// Settings → Appearance → Canvas: the work-area canvas style as a radiogroup of preview swatches. Each swatch's tile
// is painted by the same rules that paint the canvas (`app/App.canvas.css`, keyed by `data-canvas-preview`), so it
// shows exactly what the option looks like in the current theme and accent.

import type { KeyboardEvent } from "react";
import { useRef } from "react";

import { CANVAS_STYLES, type CanvasStyle } from "../../../theme/appearancePrefs";
import "./CanvasStylePicker.css";

const CANVAS_LABELS: Record<CanvasStyle, string> = {
  dots: "Dots",
  plain: "Plain",
  tonal: "Tonal",
  grain: "Grain",
};

interface CanvasStylePickerProps {
  value: CanvasStyle;
  onChange: (value: CanvasStyle) => void;
}

export function CanvasStylePicker({ value, onChange }: CanvasStylePickerProps) {
  const refs = useRef<Array<HTMLButtonElement | null>>([]);

  function onKeyDown(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    const step =
      event.key === "ArrowRight" || event.key === "ArrowDown"
        ? 1
        : event.key === "ArrowLeft" || event.key === "ArrowUp"
          ? -1
          : 0;
    if (step === 0) return;
    event.preventDefault();
    const next = (index + step + CANVAS_STYLES.length) % CANVAS_STYLES.length;
    onChange(CANVAS_STYLES[next]);
    refs.current[next]?.focus();
  }

  return (
    <div className="canvas-swatches" role="radiogroup" aria-label="Canvas">
      {CANVAS_STYLES.map((style, index) => {
        const selected = style === value;
        return (
          <button
            key={style}
            ref={(node) => {
              refs.current[index] = node;
            }}
            type="button"
            role="radio"
            aria-checked={selected}
            tabIndex={selected ? 0 : -1}
            data-canvas-option={style}
            className={`canvas-swatch${selected ? " canvas-swatch--selected" : ""}`}
            onClick={() => onChange(style)}
            onKeyDown={(event) => onKeyDown(event, index)}
          >
            <span className="canvas-swatch__tile" data-canvas-preview={style} aria-hidden="true" />
            <span className="canvas-swatch__label">{CANVAS_LABELS[style]}</span>
          </button>
        );
      })}
    </div>
  );
}
