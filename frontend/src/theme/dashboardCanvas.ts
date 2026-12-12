import type {
  CanvasImageFit,
  CanvasTexture,
  DashboardAppearance,
  GradientDirection,
} from "../features/dashboards/types/dashboard";
import {
  getContrastRatio,
  parseHexColor,
  resolveDashboardBackground,
  resolveDashboardGridBackground,
  resolveTintedSurface,
  themeAppearancePalette,
  toHexColor,
  type RgbColor,
} from "./appearance";
import {
  CONTRACT_RATIO,
  PANEL_TONE_TOKEN_MIRROR,
  adaptReadableTones,
  blendFloat,
} from "./panelReadableTones";
import { resolveImagePaint } from "./dashboardCanvasImage";
import type { Theme } from "./theme";

// HEL-2029 -- the pure resolver for a dashboard's background. `resolveDashboardCanvas(theme, appearance)` turns the stored
// appearance into the paint (gradient CSS, texture, flat overrides), the panel backdrop samples the readability guard
// evaluates (design.md D4), the always-on scrim flag and the adapted subordinate text colours. The same blends as the flat
// colour (0.55 window, 0.62 grid) are reused; every text floor is `CONTRACT_RATIO` from `panelReadableTones.ts`.

/** The window colour's tint strength over the theme app base (matches `resolveDashboardBackground`). */
const WINDOW_TINT = 0.55;
/** The grid colour's tint strength over the theme grid base (matches `resolveDashboardGridBackground`). */
const GRID_TINT = 0.62;
/** Opacity of the scrim: `--app-bg` over the backdrop (D4 "Scrim target"). One value for both themes. */
export const SCRIM_ALPHA = 0.82;
/** Rule 1 of "strong": the largest contrast between two resolved stops. */
export const STRONG_STOP_CONTRAST = 1.25;
/** The sticky header's translucent tint of `--app-surface-soft` on a gradient canvas (D5). */
export const HEADER_TINT = 0.55;
const SAMPLE_COUNT = 11;

/** Max opacity of each dashboard texture's noise tile; the texture's extreme pixels are the theme base pulled this far
 *  toward black and white (D4). `App.dashboardCanvas.css` paints the same numbers (a CSS test pins them). */
export const TEXTURE_MAX_OPACITY: Record<CanvasTexture, number> = { grain: 0.1, paper: 0.12 };

export type DashboardCanvasKind = "default" | "color" | "gradient" | "texture" | "image";

export interface AdaptedTextColors {
  textMuted: string;
  success: string;
  warning: string;
  error: string;
  /** Whole percent of `--app-text` in `--panel-secondary-text-mix`. */
  secondaryMix: number;
}

export interface DashboardCanvasPaint {
  /** The `data-dashboard-canvas` value (absent for `default`). `color` only when the window colour is set, exactly when
   *  today's `--dashboard-background-override` is. */
  kind: DashboardCanvasKind;
  /** A flat or gradient backdrop whose body text fails, or a gradient whose stops differ by 1.25:1: paint the scrim. */
  scrim: boolean;
  /** True whenever the panel backdrop is not the plain theme base, so the adapted colours are emitted. */
  adaptive: boolean;
  /** The gradient CSS or (HEL-2083) the image's `url("...")`, as `--dashboard-canvas-image`. */
  image?: string;
  /** HEL-2083: the image's `cover | contain`, as `--dashboard-canvas-size`. */
  imageFit?: CanvasImageFit;
  texture?: CanvasTexture;
  backgroundOverride?: string;
  gridOverride?: string;
  /** The flat backdrop as a CSS colour (`--dashboard-panel-backdrop`), for the scrimmed flat pinned fill. */
  backdrop?: string;
  /** Gradient only: the opaque mean of the backdrop as painted (under the scrim when strong), the fill of a pinned body
   *  cell and the base of the sticky header (`--dashboard-pinned-fill`; the D5 fallback, see design.md D5). */
  pinnedFill?: string;
  /** Backdrop samples as painted (under the scrim when strong), plus the header-tint composites on a gradient. */
  samples: RgbColor[];
  adapted: AdaptedTextColors;
}

export type EditorKind = "default" | "color" | "gradient" | "texture" | "image";

/** The editor's kind is derived, never stored twice: a canvas wins; else any flat colour (a grid-only one included). */
export function deriveEditorKind(appearance: DashboardAppearance): EditorKind {
  if (appearance.canvas !== undefined) return appearance.canvas.kind;
  return appearance.background !== "transparent" || appearance.gridBackground !== "transparent"
    ? "color"
    : "default";
}

function rgbOf(hex: string): RgbColor {
  return parseHexColor(hex) ?? { r: 0, g: 0, b: 0 };
}

const DIRECTION_CSS: Record<Exclude<GradientDirection, "radial">, string> = {
  "to-bottom": "to bottom",
  "to-right": "to right",
  "to-bottom-right": "to bottom right",
  "to-top-right": "to top right",
};

/** Each stop tinted over the theme app base by the SAME 0.55 blend as a flat window colour. */
function tintedStops(theme: Theme, stops: readonly string[]): RgbColor[] {
  return stops.map((stop) =>
    resolveTintedSurface(themeAppearancePalette[theme].appBackground, stop, WINDOW_TINT),
  );
}

/** The gradient as legacy-hex `linear-gradient`/`radial-gradient` (default sRGB interpolation, which the samples model). */
export function resolveGradientImage(
  theme: Theme,
  stops: readonly string[],
  direction: GradientDirection,
): string {
  const list = tintedStops(theme, stops).map(toHexColor).join(", ");
  return direction === "radial"
    ? `radial-gradient(ellipse at center, ${list})`
    : `linear-gradient(${DIRECTION_CSS[direction]}, ${list})`;
}

/** 11 evenly spaced points along the gradient line (the radius for radial), interpolated in sRGB channels. */
function gradientSamples(colors: readonly RgbColor[]): RgbColor[] {
  const out: RgbColor[] = [];
  for (let i = 0; i < SAMPLE_COUNT; i++) {
    const position = (i / (SAMPLE_COUNT - 1)) * (colors.length - 1);
    const index = Math.min(Math.floor(position), colors.length - 2);
    out.push(blendFloat(colors[index], colors[index + 1], position - index));
  }
  return out;
}

function maxStopContrast(colors: readonly RgbColor[]): number {
  let highest = 1;
  for (let a = 0; a < colors.length; a++) {
    for (let b = a + 1; b < colors.length; b++) {
      highest = Math.max(highest, getContrastRatio(colors[a], colors[b]));
    }
  }
  return highest;
}

function bodyFails(theme: Theme, samples: readonly RgbColor[]): boolean {
  const text = rgbOf(themeAppearancePalette[theme].defaultText);
  return samples.some((sample) => getContrastRatio(text, sample) < CONTRACT_RATIO);
}

function cssRgb(color: RgbColor): string {
  return `rgb(${Math.round(color.r)}, ${Math.round(color.g)}, ${Math.round(color.b)})`;
}

/** The channel-wise mean of the samples (a linear gradient's samples are evenly spaced, so this is its mean colour). */
function meanColor(samples: readonly RgbColor[]): RgbColor {
  const sum = samples.reduce((acc, s) => ({ r: acc.r + s.r, g: acc.g + s.g, b: acc.b + s.b }), {
    r: 0,
    g: 0,
    b: 0,
  });
  return { r: sum.r / samples.length, g: sum.g / samples.length, b: sum.b / samples.length };
}

interface Backdrop {
  bare: RgbColor[];
  strongByStops: boolean;
  flat?: RgbColor;
}

function backdropFor(theme: Theme, appearance: DashboardAppearance): Backdrop | null {
  const palette = themeAppearancePalette[theme];
  const canvas = appearance.canvas;
  if (canvas?.kind === "gradient") {
    const colors = tintedStops(theme, canvas.stops);
    return {
      bare: gradientSamples(colors),
      strongByStops: maxStopContrast(colors) >= STRONG_STOP_CONTRAST,
    };
  }
  if (canvas?.kind === "texture") {
    const base = rgbOf(palette.appBackground);
    const alpha = TEXTURE_MAX_OPACITY[canvas.texture];
    return {
      bare: [
        blendFloat(base, { r: 0, g: 0, b: 0 }, alpha),
        blendFloat(base, { r: 255, g: 255, b: 255 }, alpha),
      ],
      strongByStops: false,
    };
  }
  if (appearance.gridBackground !== "transparent") {
    const grid = resolveTintedSurface(palette.gridBackground, appearance.gridBackground, GRID_TINT);
    return { bare: [grid], strongByStops: false, flat: grid };
  }
  if (appearance.background !== "transparent") {
    const window = resolveTintedSurface(palette.appBackground, appearance.background, WINDOW_TINT);
    return { bare: [window], strongByStops: false, flat: window };
  }
  return null;
}

/** Resolves the stored appearance to its paint for `theme`. Pure. */
export function resolveDashboardCanvas(
  theme: Theme,
  appearance: DashboardAppearance,
): DashboardCanvasPaint {
  if (appearance.canvas?.kind === "image") {
    // HEL-2083: always strong; a canvas that fails the guards resolves as no canvas at all (the flat colours remain).
    const imagePaint = resolveImagePaint(theme, appearance.canvas, SCRIM_ALPHA);
    if (imagePaint !== null) return imagePaint;
    return resolveDashboardCanvas(theme, {
      background: appearance.background,
      gridBackground: appearance.gridBackground,
    });
  }
  const palette = themeAppearancePalette[theme];
  const mirror = PANEL_TONE_TOKEN_MIRROR[theme];
  const canvas = appearance.canvas;
  const backdrop = backdropFor(theme, appearance);
  const text = rgbOf(palette.defaultText);

  const kind: DashboardCanvasKind =
    canvas !== undefined
      ? canvas.kind
      : appearance.background !== "transparent"
        ? "color"
        : "default";

  const paint: DashboardCanvasPaint = {
    kind,
    scrim: false,
    adaptive: backdrop !== null,
    samples: [],
    adapted: {
      textMuted: mirror.muted,
      success: mirror.tones.success,
      warning: mirror.tones.warning,
      error: mirror.tones.error,
      secondaryMix: mirror.secondaryMixDefault,
    },
  };

  if (canvas?.kind === "gradient") {
    paint.image = resolveGradientImage(theme, canvas.stops, canvas.direction);
  } else if (canvas?.kind === "texture") {
    paint.texture = canvas.texture;
  } else {
    paint.backgroundOverride = resolveDashboardBackground(theme, appearance);
    paint.gridOverride = resolveDashboardGridBackground(theme, appearance);
  }
  if (backdrop === null) {
    paint.samples = [rgbOf(palette.appBackground)];
    return paint;
  }

  paint.scrim = backdrop.strongByStops || bodyFails(theme, backdrop.bare);
  if (backdrop.flat !== undefined) paint.backdrop = cssRgb(backdrop.flat);

  const appBase = rgbOf(palette.appBackground);
  const painted = paint.scrim
    ? backdrop.bare.map((sample) => blendFloat(sample, appBase, SCRIM_ALPHA))
    : backdrop.bare;
  const samples = [...painted];
  if (canvas?.kind === "gradient") {
    paint.pinnedFill = cssRgb(meanColor(painted));
    const soft = rgbOf(mirror.surfaceSoft);
    for (const sample of painted) samples.push(blendFloat(sample, soft, HEADER_TINT));
  }
  paint.samples = samples;

  const adapted = adaptReadableTones(theme, samples, text);
  paint.adapted = {
    textMuted: adapted.muted,
    success: adapted.tones.success,
    warning: adapted.tones.warning,
    error: adapted.tones.error,
    secondaryMix: adapted.secondaryMix,
  };
  return paint;
}
