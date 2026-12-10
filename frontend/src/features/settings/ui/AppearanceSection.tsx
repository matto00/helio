// Settings → Appearance (HEL-1572, board `Settings · Appearance`): accent, mode, type style, density, motion, canvas and the
// inert "Theme — later" row, laid out with the shared Settings rows (SettingsLayout.tsx). Every control applies
// immediately (ThemeProvider persists it); nothing here writes DOM attributes itself.

import type { CSSProperties, KeyboardEvent } from "react";
import { useRef } from "react";

import { AccentPicker } from "../../../shared/chrome/AccentPicker";
import { SegmentedRadioGroup } from "../../../shared/ui/SegmentedRadioGroup";
import { StatusChip } from "../../../shared/ui/StatusChip";
import {
  DENSITIES,
  MOTION_LEVELS,
  TYPE_STYLES,
  type Density,
  type Motion,
  type TypeStyle,
} from "../../../theme/appearancePrefs";
import { useTheme } from "../../../theme/ThemeProvider";
import type { Theme } from "../../../theme/theme";
import { CanvasStylePicker } from "./CanvasStylePicker";
import { SettingsRow, SettingsSection } from "./SettingsLayout";
import "./AppearanceSection.css";

const TYPE_STYLE_CARDS: Record<TypeStyle, { label: string; face: string }> = {
  sans: { label: "Sans + mono", face: "var(--font-face-sans)" },
  mono: { label: "Mono", face: "var(--font-face-mono)" },
  serif: { label: "Serif headings", face: "var(--font-face-serif)" },
};

const DENSITY_LABELS: Record<Density, string> = { comfortable: "Comfortable", compact: "Compact" };
const MOTION_LABELS: Record<Motion, string> = { full: "Full", subtle: "Subtle", off: "Off" };
const THEMES: readonly Theme[] = ["light", "dark"];
const THEME_LABELS: Record<Theme, string> = { light: "Light", dark: "Dark" };

function TypeStyleCards({
  value,
  onChange,
}: {
  value: TypeStyle;
  onChange: (value: TypeStyle) => void;
}) {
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
    const next = (index + step + TYPE_STYLES.length) % TYPE_STYLES.length;
    onChange(TYPE_STYLES[next]);
    refs.current[next]?.focus();
  }

  return (
    <div className="appearance__type-cards" role="radiogroup" aria-label="Type style">
      {TYPE_STYLES.map((style, index) => {
        const selected = style === value;
        const card = TYPE_STYLE_CARDS[style];
        // Each card previews its OWN face whatever style is active: the raw face token goes in as this card's
        // --font-heading, never as a font-family declaration (DESIGN.md §3).
        const preview = { "--font-heading": card.face } as CSSProperties;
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
            data-type-style-option={style}
            className={`appearance__type-card${selected ? " appearance__type-card--selected" : ""}`}
            style={preview}
            onClick={() => onChange(style)}
            onKeyDown={(event) => onKeyDown(event, index)}
          >
            <span className="appearance__type-card-title">Markets &amp; Business</span>
            <span className="appearance__type-card-number mono">140</span>
            <span className="appearance__type-card-label">{card.label}</span>
          </button>
        );
      })}
    </div>
  );
}

export function AppearanceSection() {
  const {
    accentColor,
    setAccentColor,
    theme,
    setTheme,
    typeStyle,
    setTypeStyle,
    density,
    setDensity,
    motion,
    setMotion,
    effectiveMotion,
    canvas,
    setCanvas,
  } = useTheme();

  // `appearance__label` stays on every label as the stable hook the HEL-1572 e2e specs and unit test select by.
  return (
    <SettingsSection
      title="Appearance"
      headingId="appearance-heading"
      description="Make Helio yours. Changes apply instantly and follow you across devices."
      className="appearance"
    >
      <SettingsRow label="Accent" labelClassName="appearance__label">
        <AccentPicker accentColor={accentColor} setAccentColor={setAccentColor} />
      </SettingsRow>

      {/* The light/dark choice is required in Appearance by the frontend-theme-system spec. A segmented control like
          Density and Motion; it sets the same `theme` the old single toggle button flipped (no "system" option: the
          ThemeProvider has only light and dark). */}
      <SettingsRow label="Mode" labelClassName="appearance__label">
        <SegmentedRadioGroup
          label="Mode"
          value={theme}
          onChange={setTheme}
          options={THEMES.map((value) => ({ value, label: THEME_LABELS[value] }))}
        />
      </SettingsRow>

      <SettingsRow label="Type style" labelClassName="appearance__label">
        <TypeStyleCards value={typeStyle} onChange={setTypeStyle} />
      </SettingsRow>

      <SettingsRow label="Density" labelClassName="appearance__label">
        <SegmentedRadioGroup
          label="Density"
          value={density}
          onChange={setDensity}
          options={DENSITIES.map((value) => ({ value, label: DENSITY_LABELS[value] }))}
        />
      </SettingsRow>

      <SettingsRow label="Motion" labelClassName="appearance__label">
        <SegmentedRadioGroup
          label="Motion"
          value={effectiveMotion}
          onChange={setMotion}
          options={MOTION_LEVELS.map((value) => ({ value, label: MOTION_LABELS[value] }))}
        />
        <p className="settings-row__hint">
          Defaults to your system&apos;s reduce-motion setting.
          {motion !== null && (
            <>
              {" "}
              <button
                type="button"
                className="appearance__link-btn"
                onClick={() => setMotion(null)}
              >
                Use system setting
              </button>
            </>
          )}
        </p>
      </SettingsRow>

      <SettingsRow label="Canvas" labelClassName="appearance__label">
        <CanvasStylePicker value={canvas} onChange={setCanvas} />
        <p className="settings-row__hint">The background behind every page.</p>
      </SettingsRow>

      <SettingsRow label="Theme" labelClassName="appearance__label">
        <div className="appearance__theme-later" data-testid="theme-later-row">
          <span className="appearance__theme-swatches" aria-hidden="true">
            <span className="appearance__theme-swatch appearance__theme-swatch--dark" />
            <span className="appearance__theme-swatch appearance__theme-swatch--light" />
            <span className="appearance__theme-swatch appearance__theme-swatch--accent" />
          </span>
          <span className="appearance__theme-copy">
            Stone (default). Themes bundle accent, type style, surfaces and texture in one pick.
          </span>
          <StatusChip intent="neutral">Later</StatusChip>
        </div>
      </SettingsRow>
    </SettingsSection>
  );
}
