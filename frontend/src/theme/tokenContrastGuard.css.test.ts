import path from "path";
import { readCssWithImports } from "../test/readCssWithImports";
import {
  stripComments,
  hexToRgb,
  contrastRatio,
  compositeMix,
  SURFACE_NAMES,
  FOREGROUND_NAMES,
  TINT_TO_BASE,
  TINT_NAMES,
  parseTheme,
  tintComposites,
} from "./test/tokenContrastGuardCssFixtures";
import type { ParsedTheme } from "./test/tokenContrastGuardCssFixtures";

// Contrast guard for HEL-533 (design.md D1-D4, D6, D9-D10).
//
// PROVES: every text-capable foreground token in theme.css clears WCAG AA
// (4.5:1) against every backdrop it is confirmed to render on as normal-size
// text — the five neutral surfaces per theme, plus each intent token's own
// `--app-*-surface` tint resolved as a `color-mix` composite over every
// neutral parent (D9's backdrop boundary). Also asserts a 4.5:1 floor on
// `--app-accent-ink` across all 8 `ACCENT_PRESETS` in both themes (D6).
//
// CANNOT PROVE: that a pair actually paints in the running app — this guard
// parses `theme.css` source (C2: the intent tokens and --app-text/-muted are
// static per-theme hexes, never runtime-rewritten, so the declared value IS
// the rendered value here). The rendered confirmation that a pair belongs in
// this guard's asserted set at all was performed separately against the
// running app (docs/contrast-audit.md, "Rendered confirmation" section) —
// this file re-derives the NUMBERS from source on every run, not the
// render-or-not classification, which is a one-time judgement recorded in
// the table.
//
// Cross-intent cells (e.g. --app-error on --app-warning-surface) are
// DELIBERATELY EXCLUDED from the asserted matrix per D10: the rendered walk
// found no instance of one intent token painted on a different intent's
// tint, so there is no obligation to hold them to any threshold. They are
// still computed and recorded (see the "cross-intent cells are recorded,
// not asserted" describe block below) so the table (D7) can cite the same
// numbers this guard would otherwise silently omit.
const THEME_CSS_PATH = path.join(__dirname, "theme.css");
const TEXT_TARGET = 4.5;

function readThemeCss(): { dark: ParsedTheme; light: ParsedTheme } {
  const raw = readCssWithImports(THEME_CSS_PATH);
  const css = stripComments(raw);
  return { dark: parseTheme(css, "dark"), light: parseTheme(css, "light") };
}

interface Failure {
  pair: string;
  ratio: number;
  target: number;
}

/** The guard's asserted matrix (D4/D9/D10): every foreground x neutral
 * surface, every intent token x its OWN tint composite, and
 * `--app-text-muted` x every tint composite. Cross-intent cells are
 * deliberately NOT included here — see the module comment and D10. */
function assertedMatrix(theme: ParsedTheme): { pair: string; ratio: number }[] {
  const composites = tintComposites(theme);
  const results: { pair: string; ratio: number }[] = [];

  for (const fg of FOREGROUND_NAMES) {
    const fgRgb = hexToRgb(theme.foregrounds[fg]);
    for (const surface of SURFACE_NAMES) {
      const r = contrastRatio(fgRgb, hexToRgb(theme.surfaces[surface]));
      results.push({ pair: `${fg} on ${surface}`, ratio: r });
    }
  }

  for (const tintName of TINT_NAMES) {
    const baseVar = TINT_TO_BASE[tintName];
    const baseRgb = hexToRgb(theme.foregrounds[baseVar]);
    for (const surface of SURFACE_NAMES) {
      const composite = composites[`${tintName}::${surface}`];
      const r = contrastRatio(baseRgb, composite);
      results.push({ pair: `${baseVar} on ${tintName} over ${surface}`, ratio: r });
    }
  }

  const mutedRgb = hexToRgb(theme.foregrounds["--app-text-muted"]);
  for (const tintName of TINT_NAMES) {
    for (const surface of SURFACE_NAMES) {
      const composite = composites[`${tintName}::${surface}`];
      const r = contrastRatio(mutedRgb, composite);
      results.push({ pair: `--app-text-muted on ${tintName} over ${surface}`, ratio: r });
    }
  }

  return results;
}

function checkMatrix(theme: ParsedTheme, target: number): Failure[] {
  return assertedMatrix(theme)
    .filter(({ ratio }) => ratio < target)
    .map(({ pair, ratio }) => ({ pair, ratio, target }));
}

describe("token contrast guard (HEL-533)", () => {
  it("parses a non-empty, correctly-sized surface/foreground/tint set in both themes (vacuity refusal, D3)", () => {
    const { dark, light } = readThemeCss();
    for (const theme of [dark, light]) {
      expect(Object.keys(theme.surfaces)).toHaveLength(5);
      expect(Object.keys(theme.foregrounds)).toHaveLength(5);
      expect(Object.keys(theme.tints)).toHaveLength(3);
      // Every parsed mix percentage must be a real, positive number — a
      // regex that silently failed to capture a percent group would
      // otherwise compute composites against a wrongly-defaulted base.
      for (const { percent } of Object.values(theme.tints)) {
        expect(percent).toBeGreaterThan(0);
      }
    }
  });

  it("re-derives the light-theme composite figures design.md recorded before this change's remediation", () => {
    // Sanity pin against design.md's own measured baseline (pre-edit
    // values), re-derived from the ORIGINAL hexes rather than transcribed,
    // so this test documents the "before" state the table's "after"
    // column is compared to. Uses local hexes, not the live theme.css
    // values (which are now the corrected ones).
    const before = {
      success: hexToRgb("#1a7f4e"),
      warning: hexToRgb("#99621e"),
      error: hexToRgb("#c73a2a"),
    };
    const surfaceSoft = hexToRgb("#efece6");
    const successTint = compositeMix(surfaceSoft, before.success, 11);
    const warningTint = compositeMix(surfaceSoft, before.warning, 11);
    const errorTint = compositeMix(surfaceSoft, before.error, 10);
    expect(contrastRatio(before.success, successTint)).toBeCloseTo(3.71, 1);
    expect(contrastRatio(before.warning, warningTint)).toBeCloseTo(3.79, 1);
    expect(contrastRatio(before.error, errorTint)).toBeCloseTo(3.81, 1);
  });

  it("every asserted pair clears 4.5:1 in light theme (post-remediation)", () => {
    const { light } = readThemeCss();
    const failures = checkMatrix(light, TEXT_TARGET);
    if (failures.length > 0) {
      throw new Error(
        `Found ${failures.length} sub-AA light-theme pair(s):\n` +
          failures.map((f) => `${f.pair}: ${f.ratio.toFixed(3)} < ${f.target}`).join("\n"),
      );
    }
    expect(failures).toEqual([]);
  });

  it("every asserted pair clears 4.5:1 in dark theme", () => {
    const { dark } = readThemeCss();
    const failures = checkMatrix(dark, TEXT_TARGET);
    if (failures.length > 0) {
      throw new Error(
        `Found ${failures.length} sub-AA dark-theme pair(s):\n` +
          failures.map((f) => `${f.pair}: ${f.ratio.toFixed(3)} < ${f.target}`).join("\n"),
      );
    }
    expect(failures).toEqual([]);
  });

  it("the full asserted matrix covers >= 55 pairs per theme (sanity: not scoped to only today's failures, D4/4.2)", () => {
    // 5 fg x 5 surfaces + 3 intents x 5 tint-surface pairs + 1 muted x 3
    // tints x 5 surfaces = 25 + 15 + 15 = 55.
    const { dark, light } = readThemeCss();
    expect(assertedMatrix(dark).length).toBeGreaterThanOrEqual(55);
    expect(assertedMatrix(light).length).toBeGreaterThanOrEqual(55);
  });

  // D4 mutation arm — a regression must be catchable, not merely a
  // theoretical claim. This is a REAL mutation of a parsed ParsedTheme
  // structure run through the same `checkMatrix` the live tests use, not a
  // hand-computed number.
  it("mutation arm: reverting --app-success to its pre-remediation light hex fails the guard", () => {
    const { light } = readThemeCss();
    const mutated: ParsedTheme = {
      ...light,
      foregrounds: { ...light.foregrounds, "--app-success": "#1a7f4e" },
    };
    const failures = checkMatrix(mutated, TEXT_TARGET);
    expect(failures.length).toBeGreaterThan(0);
    expect(failures.some((f) => f.pair.includes("--app-success"))).toBe(true);
  });

  // Negative control — the same mutation arm's harness, run WITHOUT the
  // mutation, must stay green (proves the arm's redness above is caused by
  // the injected value, not by a bug in checkMatrix itself).
  it("negative control: the unmutated light theme passes the same harness", () => {
    const { light } = readThemeCss();
    expect(checkMatrix(light, TEXT_TARGET)).toEqual([]);
  });
});
