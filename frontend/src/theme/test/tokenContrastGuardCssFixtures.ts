export type ThemeName = "dark" | "light";

export function stripComments(text: string): string {
  return text.replace(/\/\*[\s\S]*?\*\//g, (m) => m.replace(/[^\n]/g, " "));
}

export function extractThemeBlock(css: string, theme: ThemeName): string {
  const re = new RegExp(`:root\\[data-theme=["']${theme}["']\\]\\s*\\{([\\s\\S]*?)\\n\\}`, "m");
  const match = re.exec(css);
  if (match === null) {
    throw new Error(`could not find :root[data-theme="${theme}"] block in theme.css`);
  }
  return match[1];
}

export interface RgbColor {
  r: number;
  g: number;
  b: number;
}

export function hexToRgb(hex: string): RgbColor {
  const match = /^#([0-9a-f]{6})$/i.exec(hex);
  if (match === null) {
    throw new Error(`not a hex color: ${hex}`);
  }
  const [, h] = match;
  return {
    r: Number.parseInt(h.slice(0, 2), 16),
    g: Number.parseInt(h.slice(2, 4), 16),
    b: Number.parseInt(h.slice(4, 6), 16),
  };
}

export function relativeLuminance(c: RgbColor): number {
  const channels = [c.r, c.g, c.b].map((channel) => {
    const n = channel / 255;
    return n <= 0.03928 ? n / 12.92 : ((n + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2];
}

export function contrastRatio(a: RgbColor, b: RgbColor): number {
  const la = relativeLuminance(a);
  const lb = relativeLuminance(b);
  const hi = Math.max(la, lb);
  const lo = Math.min(la, lb);
  return (hi + 0.05) / (lo + 0.05);
}

/** Alpha-free `color-mix(in srgb, var(tint) N%, transparent)` composited
 * over an opaque neutral parent — D2's "resolve the tint, don't transcribe
 * it" requirement. */
export function compositeMix(base: RgbColor, tint: RgbColor, percent: number): RgbColor {
  const p = percent / 100;
  return {
    r: tint.r * p + base.r * (1 - p),
    g: tint.g * p + base.g * (1 - p),
    b: tint.b * p + base.b * (1 - p),
  };
}

// The five neutral surface tokens, in the order they're declared.
export const SURFACE_NAMES = [
  "--app-bg",
  "--app-surface",
  "--app-surface-soft",
  "--app-surface-raised",
  "--app-surface-strong",
] as const;

// Text-capable foreground tokens whose declared value IS their rendered
// value (C2) — accent-derived tokens are structurally excluded (C1, D9).
export const FOREGROUND_NAMES = [
  "--app-text",
  "--app-text-muted",
  "--app-success",
  "--app-warning",
  "--app-error",
] as const;

// Each intent tint's `color-mix` base token — D9's boundary (neutrals + the
// three intent tints, nothing further).
export const TINT_TO_BASE: Record<string, (typeof FOREGROUND_NAMES)[number]> = {
  "--app-success-surface": "--app-success",
  "--app-warning-surface": "--app-warning",
  "--app-error-surface": "--app-error",
};
export const TINT_NAMES = Object.keys(TINT_TO_BASE);

export interface ParsedTheme {
  surfaces: Record<string, string>;
  foregrounds: Record<string, string>;
  tints: Record<string, { percent: number; baseVar: string }>;
}

export function parseHexDecl(block: string, name: string): string {
  const re = new RegExp(`${name}\\s*:\\s*(#[0-9a-fA-F]{6})\\s*;`);
  const m = re.exec(block);
  if (m === null) {
    throw new Error(`could not parse ${name} as a literal hex from theme.css`);
  }
  return m[1].toLowerCase();
}

export function parseTintMix(block: string, name: string): { percent: number; baseVar: string } {
  const re = new RegExp(
    `${name}\\s*:\\s*color-mix\\(in srgb,\\s*var\\((--app-[\\w-]+)\\)\\s*(\\d+)%,\\s*transparent\\)`,
  );
  const m = re.exec(block);
  if (m === null) {
    throw new Error(`could not parse ${name} as a color-mix(...) tint from theme.css`);
  }
  return { baseVar: m[1], percent: Number.parseInt(m[2], 10) };
}

export function parseTheme(css: string, theme: ThemeName): ParsedTheme {
  const block = extractThemeBlock(css, theme);
  const surfaces = Object.fromEntries(SURFACE_NAMES.map((n) => [n, parseHexDecl(block, n)]));
  const foregrounds = Object.fromEntries(FOREGROUND_NAMES.map((n) => [n, parseHexDecl(block, n)]));
  const tints = Object.fromEntries(TINT_NAMES.map((n) => [n, parseTintMix(block, n)]));
  return { surfaces, foregrounds, tints };
}

/** Every intent-tint composite over every neutral surface, keyed by
 * `${tintName}::${surfaceName}`. */
export function tintComposites(theme: ParsedTheme): Record<string, RgbColor> {
  const out: Record<string, RgbColor> = {};
  for (const tintName of TINT_NAMES) {
    const { percent, baseVar } = theme.tints[tintName];
    const baseHex = theme.foregrounds[baseVar as (typeof FOREGROUND_NAMES)[number]];
    for (const surfaceName of SURFACE_NAMES) {
      const key = `${tintName}::${surfaceName}`;
      out[key] = compositeMix(hexToRgb(theme.surfaces[surfaceName]), hexToRgb(baseHex), percent);
    }
  }
  return out;
}
