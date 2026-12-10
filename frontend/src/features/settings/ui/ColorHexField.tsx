// Swatch + hex text color control for Settings → Preferences: a square native color picker beside a mono hex text
// field (and an optional remove button). Used for the default series colors and the default panel background/text,
// so every color on the page reads the same way. The native `<input type="color">` keeps its accessible name and
// value, so the picker and its tests are unchanged; only its painted swatch is styled (ColorHexField.css).

import { useState, type ReactNode } from "react";

import { TextField } from "../../../shared/ui/index";
import { getColorInputValue } from "../../../theme/appearance";
import "./ColorHexField.css";

interface ColorHexFieldProps {
  /** The stored color. */
  value: string;
  /** Picker color shown while `value` is not a 6-digit hex. */
  fallback: string;
  onChange: (next: string) => void;
  /** Accessible name of the native picker. */
  colorAriaLabel: string;
  /** Accessible name of the hex text field. */
  hexAriaLabel: string;
  /** `true`: every keystroke in the hex field is reported as typed (the series-color list stores the raw text).
   *  `false` (default): the field keeps a local draft and reports only a complete `#rrggbb`, so a half-typed value
   *  is never stored; on blur the draft snaps back to the stored color. */
  reportPartialHex?: boolean;
  /** Trailing control, e.g. a remove button. */
  trailing?: ReactNode;
  /** Id for the hex text field, so a row label can name it. */
  hexId?: string;
}

const HEX = /^#[0-9a-f]{6}$/i;

export function ColorHexField({
  value,
  fallback,
  onChange,
  colorAriaLabel,
  hexAriaLabel,
  reportPartialHex = false,
  trailing,
  hexId,
}: ColorHexFieldProps) {
  const [draft, setDraft] = useState(value);
  // Follow an outside change of `value` (the picker, a reset) -- adjusted during render, not in an effect.
  const [lastValue, setLastValue] = useState(value);
  if (value !== lastValue) {
    setLastValue(value);
    setDraft(value);
  }

  const text = reportPartialHex ? value : draft;

  function onTextChange(next: string) {
    if (reportPartialHex) {
      onChange(next);
      return;
    }
    setDraft(next);
    if (HEX.test(next)) onChange(next.toLowerCase());
  }

  return (
    <div className={`color-hex-field${trailing ? " color-hex-field--with-trailing" : ""}`}>
      <input
        type="color"
        className="color-hex-field__swatch"
        value={getColorInputValue(value, fallback)}
        onChange={(e) => onChange(e.target.value)}
        aria-label={colorAriaLabel}
      />
      <TextField
        id={hexId}
        mono
        value={text}
        onChange={(e) => onTextChange(e.target.value)}
        onBlur={reportPartialHex ? undefined : () => setDraft(value)}
        aria-label={hexAriaLabel}
        spellCheck={false}
        autoComplete="off"
      />
      {trailing}
    </div>
  );
}
