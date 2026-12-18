import { useRef, type KeyboardEvent, type ReactNode } from "react";

import "./TileRadioGroup.css";

export interface TileOption<T extends string> {
  value: T;
  label: string;
  /** A decorative icon: the label is the tile's name, so the icon is hidden from assistive tech. */
  icon: ReactNode;
}

interface TileRadioGroupProps<T extends string> {
  /** Accessible name of the group. */
  label: string;
  options: readonly TileOption<T>[];
  value: T;
  onChange: (value: T) => void;
}

/** A wrapping grid of icon tiles with single-choice radio semantics (HEL-2181): `role="radiogroup"` of `role="radio"`
 *  buttons, a roving tabindex (Tab enters at the checked tile), arrow keys moving and selecting with wrap-around, as
 *  `SegmentedRadioGroup` does. Use it where the choices are things with a picture (a connector brand); use
 *  `SegmentedRadioGroup` for a short text-only choice. */
export function TileRadioGroup<T extends string>({
  label,
  options,
  value,
  onChange,
}: TileRadioGroupProps<T>) {
  const refs = useRef<Array<HTMLButtonElement | null>>([]);
  // A value that matches no option (a brand list that lost the selected id) must not leave the group with no tab stop.
  const tabStop = options.some((option) => option.value === value) ? value : options[0]?.value;

  function onKeyDown(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    const step =
      event.key === "ArrowRight" || event.key === "ArrowDown"
        ? 1
        : event.key === "ArrowLeft" || event.key === "ArrowUp"
          ? -1
          : 0;
    if (step === 0) return;
    event.preventDefault();
    const next = (index + step + options.length) % options.length;
    onChange(options[next].value);
    refs.current[next]?.focus();
  }

  return (
    <div className="ui-tiles" role="radiogroup" aria-label={label}>
      {options.map((option, index) => {
        const selected = option.value === value;
        return (
          <button
            key={option.value}
            ref={(node) => {
              refs.current[index] = node;
            }}
            type="button"
            role="radio"
            aria-checked={selected}
            tabIndex={option.value === tabStop ? 0 : -1}
            className={`ui-tile${selected ? " ui-tile--selected" : ""}`}
            onClick={() => onChange(option.value)}
            onKeyDown={(event) => onKeyDown(event, index)}
          >
            <span className="ui-tile__icon" aria-hidden="true">
              {option.icon}
            </span>
            <span className="ui-tile__label">{option.label}</span>
          </button>
        );
      })}
    </div>
  );
}
