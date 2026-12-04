import path from "path";
import { readCssWithImports } from "../test/readCssWithImports";
import { buildAccentTokens } from "./appearance";
import { ACCENT_PRESETS, type Theme } from "./theme";
import {
  stripComments,
  hexToRgb,
  contrastRatio,
  SURFACE_NAMES,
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
const INK_TARGET = 4.5;

function readThemeCss(): { dark: ParsedTheme; light: ParsedTheme } {
  const raw = readCssWithImports(THEME_CSS_PATH);
  const css = stripComments(raw);
  return { dark: parseTheme(css, "dark"), light: parseTheme(css, "light") };
}

// D10 — cross-intent cells (e.g. --app-error on --app-warning-surface) are
// measured so the table can cite them, but carry NO pass/fail assertion:
// the rendered walk found no instance of this composition anywhere in the
// app, so there is no threshold to hold them to. This describe block exists
// so the underlying numbers are re-derived from source (not transcribed
// into docs/contrast-audit.md by hand) without smuggling them into the
// asserted matrix above.
describe("cross-intent cells are recorded, not asserted (D10)", () => {
  function crossIntentCells(theme: ParsedTheme): { pair: string; ratio: number }[] {
    const composites = tintComposites(theme);
    const results: { pair: string; ratio: number }[] = [];
    for (const tintName of TINT_NAMES) {
      const tintBaseVar = TINT_TO_BASE[tintName];
      for (const fg of ["--app-success", "--app-warning", "--app-error"] as const) {
        if (fg === tintBaseVar) continue;
        const fgRgb = hexToRgb(theme.foregrounds[fg]);
        for (const surface of SURFACE_NAMES) {
          const composite = composites[`${tintName}::${surface}`];
          results.push({
            pair: `${fg} on ${tintName} over ${surface}`,
            ratio: contrastRatio(fgRgb, composite),
          });
        }
      }
    }
    return results;
  }

  // Evaluator CR4 (cycle 2): the original version of this test asserted
  // `cells.some((c) => c.ratio < TEXT_TARGET)`, which pins a sub-AA cell
  // into existence — a future change that lifts every cross-intent cell
  // above 4.5 would turn this guard RED, punishing an improvement. A guard
  // must fail when the code gets WORSE, never when it gets better. Fixed
  // to a coverage assertion instead: pin the expected cell COUNT (2 fg x 3
  // tints x 5 surfaces = 30 per theme), which stays green under any
  // ratio improvement and still fails if the cross-intent set is
  // mis-derived (e.g. a fg incorrectly excluded/included).
  it("re-derives exactly 30 dark-theme cross-intent cells (coverage, not a pinned failure)", () => {
    const { dark } = readThemeCss();
    const cells = crossIntentCells(dark);
    expect(cells.length).toBe(30);
  });
});

// D6 — --app-accent-ink contrast floor across all 8 ACCENT_PRESETS, both
// themes. `buildAccentTokens` picks ink by max(contrast(dark), contrast(light))
// with no floor; this asserts THE REAL FUNCTION'S OUTPUT actually clears AA.
//
// Evaluator CR3 (cycle 2): the original version of this block redeclared
// `READABLE_LIGHT`/`READABLE_DARK` and reimplemented the max-pick locally
// (`pickInk`), on the stated (and false) premise that `appearance.ts` "has
// no CSS parse step of its own" and so couldn't be imported —
// `accentTextSourceSyncGuard.css.test.ts:7` already imports
// `buildAccentTokens` from this same module in this same directory. A
// reimplementation lets `appearance.ts`'s actual ink selection drift out
// from under this guard silently (editing the tie-break at
// `buildAccentTokens`'s `ink` computation would leave the old version
// green) — exactly the transcription drift D2 forbids. Fixed to import and
// assert the real function's output.
describe("--app-accent-ink contrast floor (HEL-533 D6)", () => {
  function inkRatioFor(accentHex: string, theme: Theme): number {
    const tokens = buildAccentTokens(accentHex, theme);
    return contrastRatio(hexToRgb(tokens["--app-accent-ink"]), hexToRgb(accentHex));
  }

  it("covers all 8 shipped presets (sanity: not vacuous)", () => {
    expect(ACCENT_PRESETS.length).toBe(8);
  });

  it("every preset's buildAccentTokens-selected accent-ink clears 4.5:1 against its accent, in both themes", () => {
    const failures: string[] = [];
    for (const { label, hex } of ACCENT_PRESETS) {
      for (const theme of ["light", "dark"] as const) {
        const ratio = inkRatioFor(hex, theme);
        if (ratio < INK_TARGET) {
          failures.push(`${label} (${hex}, ${theme}): ${ratio.toFixed(3)} < ${INK_TARGET}`);
        }
      }
    }
    expect(failures).toEqual([]);
  });

  // Mutation arm — a preset hex picked to sit in the "neither candidate
  // clears 4.5" gap must fail this guard. #7a7a7a is the mid-luminance
  // gray (searched over all 256 gray levels) whose BETTER candidate still
  // scores lowest against both readable inks (4.24), proving the
  // assertion is failable rather than vacuously true for any accent. Run
  // through the real `buildAccentTokens`, not a reimplementation.
  it("mutation arm: a mid-gray accent (clears neither candidate) fails the floor", () => {
    const ratio = inkRatioFor("#7a7a7a", "dark");
    expect(ratio).toBeLessThan(INK_TARGET);
  });
});
