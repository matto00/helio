import { getContrastRatio, parseHexColor, toHexColor, type RgbColor } from "./appearanceColor";

// HEL-1046 — the literal-hex surfaces a `:focus-visible` ring can land on,
// copied from theme.css's two `:root[data-theme=...]` blocks (dark
// `--app-bg`/`--app-surface`/`--app-surface-soft`/`--app-surface-raised`/
// `--app-surface-strong`, then the light equivalents in the same order).
// SYNC OBLIGATION: if theme.css changes any of these five tokens in either
// theme block, update this list too — `focusRingTokenGuard.css.test.ts`
// re-parses theme.css directly and will go red if this list drifts from it.
// Deliberately excludes `--app-bg-accent`/`--app-bg-secondary` (those are
// themselves `color-mix(... var(--app-accent) ...)` outputs, so scoring the
// ring against them would make the derivation circular on its own accent).
const FOCUS_RING_SURFACES: readonly string[] = [
  // dark theme (:root[data-theme="dark"])
  "#0f0e0d",
  "#1a1816",
  "#161514",
  "#232019",
  "#262320",
  // light theme (:root[data-theme="light"])
  "#f4f2ed",
  "#fdfcfa",
  "#efece6",
  "#ffffff",
  "#ffffff",
];

const FOCUS_RING_CONTRAST_TARGET = 3.0;

function minContrastAgainstFocusRingSurfaces(color: RgbColor): number {
  let min = Number.POSITIVE_INFINITY;
  for (const hex of FOCUS_RING_SURFACES) {
    const surface = parseHexColor(hex);
    if (surface === null) {
      continue;
    }
    const ratio = getContrastRatio(color, surface);
    if (ratio < min) {
      min = ratio;
    }
  }
  return min;
}

export function darkenTowardBlack(color: RgbColor, percent: number): RgbColor {
  const factor = 1 - percent / 100;
  return {
    r: Math.round(color.r * factor),
    g: Math.round(color.g * factor),
    b: Math.round(color.b * factor),
  };
}

/**
 * Derives the MINIMUM darkening of `hex` (toward black, in TypeScript — not
 * CSS `color-mix`, so the result is an exact 8-bit hex with no rounding path
 * back below the 3:1 floor) that clears `FOCUS_RING_CONTRAST_TARGET` against
 * every surface in `FOCUS_RING_SURFACES` (both themes). Theme-independent by
 * construction (design.md D3): one value serves both themes because the
 * search takes the minimum contrast over ALL surfaces, not a per-theme pair.
 *
 * Returns `null` only for an unparseable hex — callers fall back to the
 * static `:root` default in that case (same contract as `buildAccentTokens`
 * returning `{}`), never to a thrown error or an unsafe value.
 *
 * HEL-1050 D7 — carrying the corrected derivation rationale here, not only
 * in a run artifact that dies with the worktree: `FOCUS_RING_SURFACES` is
 * deliberately the ten literal theme hexes CLOSEST IN LUMINANCE to a
 * mid-luminance accent (`--app-surface-soft` #efece6 in light,
 * `--app-surface-strong` #262320 in dark), not the palette extremes
 * (`#ffffff`/the v2 canvas). For a mid-luminance colour the extremes are the
 * EASIEST surfaces to clear, not the hardest — HEL-1046 derived against the
 * extremes once and would have shipped a ring scoring 2.58-2.99 against the
 * real binding surfaces, its own accessibility defect passing its own
 * proof. Any caller of this function that substitutes a different surface
 * set must re-derive against the actual rendering surface, not assume the
 * extremes are conservative.
 *
 * The same reasoning is why a colour derived here is NOT a universal
 * guarantee: this function's 3:1 floor holds against exactly the ten
 * literal theme surfaces in `FOCUS_RING_SURFACES` — a border/box-shadow
 * indicator rendered against a surface OUTSIDE that set (e.g. a
 * user-chosen panel background, `PanelGrid.css`'s title input — HEL-1050
 * D8, HEL-1051) is not covered, and no single derived colour can be, since
 * the user's chosen background can be arbitrarily close to whatever colour
 * is chosen.
 */
export function deriveFocusRingColor(hex: string): string | null {
  const rgb = parseHexColor(hex);
  if (rgb === null) {
    return null;
  }

  if (minContrastAgainstFocusRingSurfaces(rgb) >= FOCUS_RING_CONTRAST_TARGET) {
    return hex.toLowerCase();
  }

  for (let percent = 1; percent <= 100; percent++) {
    const darkened = darkenTowardBlack(rgb, percent);
    if (minContrastAgainstFocusRingSurfaces(darkened) >= FOCUS_RING_CONTRAST_TARGET) {
      return toHexColor(darkened);
    }
  }

  // Unreachable for any real accent — design.md D1 proves the 3:1 window is
  // non-empty (width 0.0953), and black (`#000000`) trivially clears every
  // surface here. Kept as an explicit, safe last resort rather than a thrown
  // error, so the derivation stays total (task 1.2).
  return "#000000";
}
