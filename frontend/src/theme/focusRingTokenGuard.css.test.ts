import path from "path";
import { readCssWithImports } from "../test/readCssWithImports";
import { buildAccentTokens, deriveFocusRingColor } from "./appearance";
import { ACCENT_PRESETS, DefaultAccentColorByTheme } from "./theme";
import { stripComments } from "./test/focusRingTokenGuardCssFixtures";

// Focus-ring contrast guard for HEL-1046 (design.md D1/D4).
//
// PROVES: `--app-focus-ring-color` — for the static `:root` value and for
// every derivation of all 8 `ACCENT_PRESETS` hexes — clears a 3:1 contrast
// ratio against EVERY surface declared in EITHER `:root[data-theme=...]`
// block of theme.css, at the moment this test runs.
//
// CANNOT PROVE: that the ring is actually PAINTED with that computed style
// on a genuinely focused element in a real browser. jsdom does not compute
// style (HEL-1005); that is task 5's real-browser evidence, recorded in
// `.concertino/runs/HEL-1046/evidence/`, not this file.
//
// D1/D4 — the binding surfaces are an OUTPUT of this guard, not an
// assumption: it RE-READS every `--app-bg`/`--app-surface*` literal-hex
// declaration from theme.css itself on every run (not a hardcoded
// `#efece6`/`#262320` pair, and not the palette extremes `#ffffff`/
// the v2 canvas — see design.md D1 on why the round-1 defect was exactly a
// hardcoded, wrong binding pair). If theme.css's surface set changes (e.g.
// HEL-866), this guard re-derives the new minimum and fails if the current
// token no longer clears it — it does not assert a value pinned at write
// time.
const THEME_CSS_PATH = path.join(__dirname, "theme.css");
const FOCUS_RING_TARGET = 3.0;

/** Extracts a `:root[data-theme="X"] { ... }` block's raw body text. */
function extractThemeBlock(css: string, theme: "dark" | "light"): string {
  const re = new RegExp(`:root\\[data-theme=["']${theme}["']\\]\\s*\\{([\\s\\S]*?)\\n\\}`, "m");
  const match = re.exec(css);
  if (match === null) {
    throw new Error(`could not find :root[data-theme="${theme}"] block in theme.css`);
  }
  return match[1];
}

/**
 * Every literal `--app-bg*`/`--app-surface*` hex declared in a theme block —
 * i.e. every plain, non-accent-tinted surface a focused element can render
 * on top of. Deliberately excludes `--app-bg-accent`/`--app-bg-secondary`:
 * those are `color-mix(... var(--app-accent) ...)` outputs, so including
 * them would make "the surfaces the ring is scored against" depend on the
 * very accent the ring is derived from.
 */
function extractLiteralSurfaces(blockText: string): string[] {
  const hexRe = /--app-(?:bg|surface(?:-\w+)?)\s*:\s*(#[0-9a-fA-F]{6})\s*;/g;
  const hexes: string[] = [];
  let m: RegExpExecArray | null;
  while ((m = hexRe.exec(blockText))) {
    hexes.push(m[1].toLowerCase());
  }
  return hexes;
}

function readAllSurfaces(): string[] {
  const raw = readCssWithImports(THEME_CSS_PATH);
  const css = stripComments(raw);
  const dark = extractLiteralSurfaces(extractThemeBlock(css, "dark"));
  const light = extractLiteralSurfaces(extractThemeBlock(css, "light"));
  return [...dark, ...light];
}

function readStaticFocusRingColor(): string {
  const raw = readCssWithImports(THEME_CSS_PATH);
  const css = stripComments(raw);
  const m = /--app-focus-ring-color\s*:\s*(#[0-9a-fA-F]{6})\s*;/.exec(css);
  if (m === null) {
    throw new Error("--app-focus-ring-color is not declared in theme.css");
  }
  return m[1].toLowerCase();
}

function hexToRgb(hex: string): { r: number; g: number; b: number } {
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

function relativeLuminance(c: { r: number; g: number; b: number }): number {
  const channels = [c.r, c.g, c.b].map((channel) => {
    const n = channel / 255;
    return n <= 0.03928 ? n / 12.92 : ((n + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2];
}

function contrastRatio(hexA: string, hexB: string): number {
  const la = relativeLuminance(hexToRgb(hexA));
  const lb = relativeLuminance(hexToRgb(hexB));
  const hi = Math.max(la, lb);
  const lo = Math.min(la, lb);
  return (hi + 0.05) / (lo + 0.05);
}

function minContrastAgainstAllSurfaces(ringHex: string, surfaces: string[]): number {
  return Math.min(...surfaces.map((surface) => contrastRatio(ringHex, surface)));
}

describe("focus-ring contrast guard (HEL-1046)", () => {
  it("re-derives at least 9 literal surfaces from theme.css (sanity: the walk isn't vacuous)", () => {
    const surfaces = readAllSurfaces();
    // 5 per theme (--app-bg, --app-surface, --app-surface-soft,
    // --app-surface-raised, --app-surface-strong) x 2 themes = 10, though
    // light's -raised/-strong happen to collide on #ffffff today. Asserting
    // >= 9 (not an exact literal count) keeps this from being the kind of
    // brittle pin that goes stale for an unrelated reason.
    expect(surfaces.length).toBeGreaterThanOrEqual(9);
  });

  it("includes --app-surface-soft (light) and --app-surface-strong (dark) — the D1 binding pair", () => {
    // Not asserting these are the MINIMUM (that would re-hardcode the
    // binding pair this guard exists to avoid assuming) — only that they are
    // present in the re-derived set, so a future edit that accidentally
    // drops one of them from theme.css is caught here too.
    const surfaces = readAllSurfaces();
    expect(surfaces).toContain("#efece6");
    expect(surfaces).toContain("#262320");
  });

  it("the static :root --app-focus-ring-color clears 3:1 against every re-derived surface", () => {
    const surfaces = readAllSurfaces();
    const ring = readStaticFocusRingColor();
    const min = minContrastAgainstAllSurfaces(ring, surfaces);
    expect(min).toBeGreaterThanOrEqual(FOCUS_RING_TARGET);
  });

  it("the static value equals deriveFocusRingColor(DefaultAccentColorByTheme.dark) — no drift", () => {
    const ring = readStaticFocusRingColor();
    expect(ring).toBe(deriveFocusRingColor(DefaultAccentColorByTheme.dark)?.toLowerCase());
  });

  it("every one of the 8 accent presets' derived ring color clears 3:1 against every re-derived surface", () => {
    const surfaces = readAllSurfaces();
    const failures: string[] = [];
    for (const { label, hex } of ACCENT_PRESETS) {
      const derived = deriveFocusRingColor(hex);
      if (derived === null) {
        failures.push(`${label} (${hex}): deriveFocusRingColor returned null`);
        continue;
      }
      const min = minContrastAgainstAllSurfaces(derived, surfaces);
      if (min < FOCUS_RING_TARGET) {
        failures.push(`${label} (${hex} → ${derived}): min contrast ${min.toFixed(3)} < 3.0`);
      }
    }
    expect(failures).toEqual([]);
  });

  // D4 mutation arm 1 — reverting the ring to the raw (undarkened, or
  // accent-bound) value must go RED. This is the guard's own required
  // negative control: run manually, not in CI, since it asserts the
  // OPPOSITE of the shipped state. See the comment below for how to
  // reproduce it by hand rather than baking a self-defeating branch into
  // this file.
  //
  // Manual repro (confirmed during implementation, not committed as code):
  //   1. Temporarily set `--app-focus-ring: 2px solid var(--app-accent);` in
  //      theme.css (theme.css's dead per-theme --app-accent lines make the
  //      rendered accent Orange #f97316 either way).
  //   2. Re-run this file's third test with the ring hardcoded to `#f97316`
  //      instead of `readStaticFocusRingColor()`.
  //   3. min contrast against #efece6 is 2.87 (< 3.0) — RED, confirming the
  //      guard is failable by mutation, not vacuously green.
  it("documents the confirmed mutation-red result for the guard-cannot-fail check (D4)", () => {
    // #f97316 (Orange, undarkened) against theme.css's own re-derived
    // surfaces — this is the literal mutation from the comment above,
    // executed here so the guard carries its own falsifiability evidence
    // instead of relying on a prose claim never re-run.
    const surfaces = readAllSurfaces();
    const undarkenedOrange = "#f97316";
    const min = minContrastAgainstAllSurfaces(undarkenedOrange, surfaces);
    expect(min).toBeLessThan(FOCUS_RING_TARGET);
  });
});

describe("--app-accent-strong is not a conforming focus colour (HEL-1050 D5a, HEL-1669)", () => {
  // HEL-1669: --app-accent-strong is runtime-written by buildAccentTokens (ink-aware), so the value
  // that actually renders is that function's output -- not theme.css's static pre-effect fallback.
  it("at least one accent preset fails 3:1 for the rendered --app-accent-strong in at least one theme, and Yellow is among the failures", () => {
    const raw = readCssWithImports(THEME_CSS_PATH);
    const css = stripComments(raw);
    const darkSurfaces = extractLiteralSurfaces(extractThemeBlock(css, "dark"));
    const lightSurfaces = extractLiteralSurfaces(extractThemeBlock(css, "light"));

    const failingPresets: string[] = [];
    for (const { label, hex } of ACCENT_PRESETS) {
      const darkHex = buildAccentTokens(hex, "dark")["--app-accent-strong"];
      const lightHex = buildAccentTokens(hex, "light")["--app-accent-strong"];
      expect(darkHex).toMatch(/^#[0-9a-f]{6}$/);
      expect(lightHex).toMatch(/^#[0-9a-f]{6}$/);
      const darkMin = Math.min(...darkSurfaces.map((s) => contrastRatio(darkHex, s)));
      const lightMin = Math.min(...lightSurfaces.map((s) => contrastRatio(lightHex, s)));

      if (darkMin < FOCUS_RING_TARGET || lightMin < FOCUS_RING_TARGET) {
        failingPresets.push(label);
      }
    }

    // Not vacuous: assert at least one preset actually fails.
    expect(failingPresets.length).toBeGreaterThan(0);
    expect(failingPresets).toContain("Yellow");
  });
});
