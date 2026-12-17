import type { Theme } from "./theme";
import type { DashboardAppearance } from "../features/dashboards/types/dashboard";
import type { ChartAppearance, PanelAppearance } from "../features/panels/types/panel";
import {
  blendColors,
  getContrastRatio,
  parseHexColor,
  readableDarkText,
  readableLightText,
  toRgbString,
  type RgbColor,
} from "./appearanceColor";
export { getContrastRatio, parseHexColor, toHexColor, type RgbColor } from "./appearanceColor";
export { deriveFocusRingColor } from "./appearanceFocusRing";
export {
  ACCENT_STRONG_MIX_PERCENT,
  ACCENT_TEXT_INLINE_TINT_STRENGTHS,
  ACCENT_TEXT_NEUTRAL_SURFACES,
  ACCENT_TEXT_TOKEN_TINT_STRENGTHS,
  SELECTION_BASE_HEX,
  SELECTION_TINT_STRENGTH,
  applyAccentTokens,
  buildAccentTokens,
  deriveAccentStrong,
  deriveAccentTextColor,
} from "./appearanceAccent";
export const defaultDashboardAppearance: DashboardAppearance = {
  background: "transparent",
  gridBackground: "transparent",
};

export const defaultPanelAppearance: PanelAppearance = {
  background: "transparent",
  color: "inherit",
  transparency: 0,
};

/** Shared default chart appearance — mirrors the backend `ChartAppearance.Default`
 *  (`domain/model.scala`) except for the legend, which it deliberately leaves out: a chart with no legend setting shows
 *  one only when it draws several series (HEL-1566), while the backend still completes a stored appearance with
 *  `legend: {show: true, position: "top"}`. Kept here (not private to `PanelDetailModal.tsx`) so
 *  both the edit pane and the creation payload builder compose the same base
 *  instead of duplicating it (HEL-305 D3). */
export const defaultChartAppearance: ChartAppearance = {
  seriesColors: [
    "#5470c6",
    "#91cc75",
    "#fac858",
    "#ee6666",
    "#73c0de",
    "#3ba272",
    "#fc8452",
    "#9a60b4",
  ],
  tooltip: { enabled: true },
  axisLabels: {
    x: { show: true, label: "" },
    y: { show: true, label: "" },
  },
  chartType: "line",
};

// dashboardAppearanceEditorFallback / panelAppearanceEditorFallback /
// panelTextEditorFallback are literal copies of theme.css's dark-theme
// --app-surface-raised / --app-surface / --app-text (the editors' color
// inputs default to the dark palette regardless of the active theme) — if
// those theme.css values ever change, update these three too.
//
// dashboardGridAppearanceEditorFallback is a deliberately hand-tuned value
// (not derived from any single theme.css token) and doesn't need the same
// lockstep treatment.
export const dashboardAppearanceEditorFallback = "#232019";
export const dashboardGridAppearanceEditorFallback = "#2a2620";
export const panelAppearanceEditorFallback = "#1a1816";
export const panelTextEditorFallback = "#f2efe9";

// appBackground / panelSurface / defaultText (both theme entries below) are
// literal copies of theme.css's --app-bg / --app-surface / --app-text for
// that theme — the blend math here can't read CSS custom properties, so if
// theme.css's values for those tokens ever change, update the matching
// entries here too (values verified matching at time of writing).
//
// gridBackground (both entries) is a deliberately hand-tuned value, not
// derived from any single theme.css token — no sync obligation for it.
export const themeAppearancePalette: Record<
  Theme,
  {
    appBackground: string;
    gridBackground: string;
    panelSurface: string;
    defaultText: string;
  }
> = {
  dark: {
    appBackground: "#0f0e0d",
    gridBackground: "#191715",
    panelSurface: "#1a1816",
    defaultText: "#f2efe9",
  },
  light: {
    appBackground: "#f4f2ed",
    gridBackground: "#fdfcfa",
    panelSurface: "#fdfcfa",
    defaultText: "#211d19",
  },
};

export function clampTransparency(value: number): number {
  return Math.max(0, Math.min(1, value));
}

export function getColorInputValue(value: string, fallback: string): string {
  return /^#[0-9a-f]{6}$/i.test(value) ? value : fallback;
}

// F-124 — theme-aware counterparts of `panelAppearanceEditorFallback` /
// `panelTextEditorFallback` above. Those two constants are frozen to the dark
// theme's values, so a panel's Background/Text `<input type="color">`
// swatches showed the wrong "current" color for a panel that has never had
// an override set while viewing in light theme (e.g. a near-black Background
// swatch on a light-theme panel that actually renders near-white). Callers
// that need the fallback to track the active theme (`PanelDetailModal.tsx`)
// should use these instead of the raw constants.
export function getPanelAppearanceEditorFallback(theme: Theme): string {
  return themeAppearancePalette[theme].panelSurface;
}

export function getPanelTextEditorFallback(theme: Theme): string {
  return themeAppearancePalette[theme].defaultText;
}

export function resolveTintedSurface(
  baseColor: string,
  overrideColor: string,
  tintStrength: number,
): RgbColor {
  const base = parseHexColor(baseColor);
  const tint = parseHexColor(overrideColor);

  if (base === null) {
    return { r: 0, g: 0, b: 0 };
  }

  if (overrideColor === "transparent" || tint === null) {
    return base;
  }

  return blendColors(base, tint, tintStrength);
}

export function resolveDashboardBackground(
  theme: Theme,
  appearance: DashboardAppearance,
): string | undefined {
  if (appearance.background === "transparent") {
    return undefined;
  }

  // Tint strength 0.55 — the user-chosen color dominates the blend so a preset
  // reads as its intended color in both themes (e.g. a dark "Twilight" preset
  // renders dark even over the light theme's near-white base, instead of washing
  // out to pale gray). Still blended (not raw) so the result harmonizes slightly
  // with the theme base and stays opaque.
  const resolved = resolveTintedSurface(
    themeAppearancePalette[theme].appBackground,
    appearance.background,
    0.55,
  );

  return toRgbString(resolved);
}

export function resolveDashboardGridBackground(
  theme: Theme,
  appearance: DashboardAppearance,
): string | undefined {
  if (appearance.gridBackground === "transparent") {
    return undefined;
  }

  // Slightly stronger than the window background (0.55) so the grid reads as a
  // distinct step within the same preset color.
  const resolved = resolveTintedSurface(
    themeAppearancePalette[theme].gridBackground,
    appearance.gridBackground,
    0.62,
  );

  // Opaque by design: surfaces must read identically regardless of what sits
  // behind them, so the grid override never lets the shell bleed through.
  return toRgbString(resolved);
}

export function buildPanelSurface(theme: Theme, background: string, transparency: number): string {
  // Panel tint strength 0.24 — slightly stronger than the dashboard (0.22) so
  // panel color overrides read more distinctly on top of the blended shell backdrop.
  const resolved = resolveTintedSurface(
    themeAppearancePalette[theme].panelSurface,
    background,
    0.24,
  );
  // Alpha formula: fully opaque at transparency=0 → 0.15 at transparency=1.0.
  // Opaque-by-default is intentional: panels must not tint through when the
  // dashboard background changes. Translucency is strictly user-opted-in.
  const alpha = 1 - clampTransparency(transparency) * 0.85;

  return toRgbString(resolved, alpha);
}

/** The opaque tinted panel surface (`buildPanelSurface` minus its alpha). */
export function resolvePanelSurfaceRgb(theme: Theme, background: string): RgbColor {
  return resolveTintedSurface(themeAppearancePalette[theme].panelSurface, background, 0.24);
}

export function resolvePanelTextColor(
  theme: Theme,
  background: string,
  transparency: number,
  color: string,
): string {
  const surface = resolveTintedSurface(
    themeAppearancePalette[theme].panelSurface,
    background,
    0.24,
  );
  const preferred =
    color !== "inherit"
      ? parseHexColor(color)
      : parseHexColor(themeAppearancePalette[theme].defaultText);
  const lightCandidate = parseHexColor(readableLightText);
  const darkCandidate = parseHexColor(readableDarkText);

  if (preferred !== null && getContrastRatio(preferred, surface) >= 4.5) {
    return color === "inherit" ? themeAppearancePalette[theme].defaultText : color;
  }

  if (lightCandidate !== null && darkCandidate !== null) {
    return getContrastRatio(lightCandidate, surface) >= getContrastRatio(darkCandidate, surface)
      ? readableLightText
      : readableDarkText;
  }

  return themeAppearancePalette[theme].defaultText;
}

/**
 * The text colour a chart renders its axis labels, axis names, legend and
 * global text style with. An explicit `appearance.color` passes through
 * unchanged; `"inherit"`/absent/empty resolve to what the panel card's body
 * text resolves to: the live `--app-text` token (`liveTextToken`, read from
 * the DOM by `resolveChartTheme()`) unless the card would flip to a readable
 * literal on a tinted surface, in which case the chart flips with it.
 * ECharts cannot use the literal string `"inherit"`: it reaches the canvas as
 * an invalid `fillStyle`, so text paints in whatever colour the canvas last had.
 */
export function resolveChartTextColor(
  theme: Theme,
  appearance: { color?: string; background?: string; transparency?: number } | undefined,
  liveTextToken: string,
): string {
  const explicit = appearance?.color;
  if (explicit && explicit !== "inherit") {
    return explicit;
  }
  const resolved = resolvePanelTextColor(
    theme,
    appearance?.background ?? "transparent",
    appearance?.transparency ?? 0,
    "inherit",
  );
  return resolved === themeAppearancePalette[theme].defaultText ? liveTextToken : resolved;
}

/**
 * Returns the WCAG contrast ratio between the resolved dashboard background
 * and the theme's default text color. Returns `null` when `appearance.background`
 * is "transparent" (the theme's own background is used, which is always legible).
 */
export function getDashboardBgContrastRatio(
  theme: Theme,
  appearance: DashboardAppearance,
): number | null {
  if (appearance.background === "transparent") {
    return null;
  }

  // F-013 — tint strength must match `resolveDashboardBackground`'s blend
  // (0.55) exactly, not a separate, much weaker 0.22 tint. The mismatch meant
  // this check was scored against a color the user never actually sees (a
  // near-white wash), so real low-contrast backgrounds (the user-chosen color
  // dominates at 0.55) never tripped the warning. Kept as two call sites
  // rather than parsing `resolveDashboardBackground`'s rgba string back into
  // an `RgbColor` — same blend, no string round-trip.
  const resolvedBg = resolveTintedSurface(
    themeAppearancePalette[theme].appBackground,
    appearance.background,
    0.55,
  );
  const textColor = parseHexColor(themeAppearancePalette[theme].defaultText);

  if (textColor === null) {
    return null;
  }

  return getContrastRatio(resolvedBg, textColor);
}
