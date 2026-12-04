import { buildAccentTokens, deriveAccentStrong, deriveFocusRingColor } from "./appearance";
import { ACCENT_PRESETS, DefaultAccentColorByTheme } from "./theme";
import { hexToRgb, relativeLuminance, contrastRatio } from "./test/appearanceFixtures";

// Independently reconstructed from theme.css's two `:root[data-theme=...]`
// blocks (not imported from appearance.ts) so this test can't be fooled by
// a bug shared between the production surface list and the test's copy.
const ALL_SURFACES = [
  "#0f0e0d",
  "#1a1816",
  "#161514",
  "#232019",
  "#262320",
  "#f4f2ed",
  "#fdfcfa",
  "#efece6",
  "#ffffff",
];

describe("deriveFocusRingColor (HEL-1046)", () => {
  it("returns null for an unparseable hex — callers fall back to the static :root default", () => {
    expect(deriveFocusRingColor("not-a-color")).toBeNull();
  });

  it("clears 3:1 against every declared surface, in both themes, for all 8 accent presets", () => {
    for (const { hex } of ACCENT_PRESETS) {
      const derived = deriveFocusRingColor(hex);
      expect(derived).not.toBeNull();
      if (derived === null) continue;
      for (const surface of ALL_SURFACES) {
        expect(contrastRatio(derived, surface)).toBeGreaterThanOrEqual(3.0);
      }
    }
  });

  // The concrete per-preset values (task 1.1's measured-need table) are
  // pinned separately below ("darkens the presets that need it") — this
  // test only asserts the >= 3:1 PROPERTY holds for all 8, so a silent
  // change in the required darkening for any one preset is caught there,
  // not here.

  it("leaves the three already-passing presets (Red/Purple/Blue) unchanged — 0% darkening", () => {
    expect(deriveFocusRingColor("#ef4444")).toBe("#ef4444");
    expect(deriveFocusRingColor("#a855f7")).toBe("#a855f7");
    expect(deriveFocusRingColor("#3b82f6")).toBe("#3b82f6");
  });

  it("darkens the presets that need it (measured-need table, task 1.1)", () => {
    expect(deriveFocusRingColor("#f97316")).toBe("#db6513"); // Orange, 12%
    expect(deriveFocusRingColor("#ec4899")).toBe("#ea4797"); // Pink, 1%
    expect(deriveFocusRingColor("#06b6d4")).toBe("#0595ae"); // Cyan, 18%
    expect(deriveFocusRingColor("#22c55e")).toBe("#1b9c4a"); // Green, 21%
    expect(deriveFocusRingColor("#eab308")).toBe("#a88106"); // Yellow, 28%
  });

  // Anti-drift for task 4b.1's static `theme.css` value: `#db6513` must
  // equal the derivation applied to `DefaultAccentColorByTheme.dark`
  // (`#f97316`), not an independently hand-typed hex — otherwise the static
  // pre-hydration fallback and the runtime-derived value could silently
  // diverge. Mutating either side (a well-defined right-hand side, unlike a
  // symbol that doesn't exist) turns this red.
  it("the static theme.css value equals deriveFocusRingColor(DefaultAccentColorByTheme.dark)", () => {
    expect(deriveFocusRingColor(DefaultAccentColorByTheme.dark)).toBe("#db6513");
  });
});

// HEL-1669 -- the primary-button hover fill (--app-accent-strong) is derived AWAY from the ink, so ink on
// hover is never below ink on rest and stays >= 4.5:1 in both themes.
describe("--app-accent-strong derivation (HEL-1669)", () => {
  const INK_DARK = "#181511";
  const INK_LIGHT = "#fdfcfa";
  // Same rule as buildAccentTokens (kept local: calling it 140k times is slow).
  const inkFor = (hex: string) =>
    contrastRatio(INK_DARK, hex) >= contrastRatio(INK_LIGHT, hex) ? INK_DARK : INK_LIGHT;
  const themes = ["light", "dark"] as const;

  it.each(
    [
      ...ACCENT_PRESETS.map((p) => p.hex),
      DefaultAccentColorByTheme.dark,
      DefaultAccentColorByTheme.light,
    ].flatMap((hex) => themes.map((theme) => [hex, theme] as const)),
  )("ink on strong for %s in %s is >= 4.5 and >= rest", (hex, theme) => {
    const tokens = buildAccentTokens(hex, theme);
    const strong = tokens["--app-accent-strong"];
    expect(strong).toMatch(/^#[0-9a-f]{6}$/);
    const ink = tokens["--app-accent-ink"];
    expect(contrastRatio(ink, strong)).toBeGreaterThanOrEqual(4.5);
    expect(contrastRatio(ink, strong)).toBeGreaterThanOrEqual(contrastRatio(ink, hex));
  });

  it("inkFor agrees with buildAccentTokens on the presets", () => {
    for (const { hex } of ACCENT_PRESETS) {
      expect(inkFor(hex)).toBe(buildAccentTokens(hex, "light")["--app-accent-ink"]);
    }
    expect(inkFor("#1d4ed8")).toBe(buildAccentTokens("#1d4ed8", "light")["--app-accent-ink"]);
  });

  it("holds over a dense sRGB sweep (every 5th value per channel, plus 255), incl. light-ink accents", () => {
    const values = [...Array.from({ length: 52 }, (_, i) => i * 5), 255];
    let sawLightInk = false;
    let sawDarkInk = false;
    const h = (n: number) => n.toString(16).padStart(2, "0");
    for (const r of values) {
      for (const g of values) {
        for (const b of values) {
          const hex = `#${h(r)}${h(g)}${h(b)}`;
          const ink = inkFor(hex);
          if (ink === INK_LIGHT) sawLightInk = true;
          if (ink === INK_DARK) sawDarkInk = true;
          for (const theme of themes) {
            const strong = deriveAccentStrong(hex, theme) as string;
            const strongC = contrastRatio(ink, strong);
            // 4.5 floor: the weakest point of the cube is 4.96 (light) / 4.86 (dark).
            if (strongC < 4.5 || strongC < contrastRatio(ink, hex) - 1e-9) {
              throw new Error(`${hex} ${theme}: ink ${ink} on ${strong} = ${strongC}`);
            }
          }
        }
      }
    }
    expect(sawLightInk).toBe(true);
    expect(sawDarkInk).toBe(true);
  });

  it("dark theme matches the previous 22%-toward-white color-mix within 1 per channel for every preset", () => {
    for (const { hex } of ACCENT_PRESETS) {
      const a = hexToRgb(hex);
      const s = hexToRgb(buildAccentTokens(hex, "dark")["--app-accent-strong"]);
      for (const k of ["r", "g", "b"] as const) {
        expect(Math.abs(s[k] - (a[k] * 0.78 + 255 * 0.22))).toBeLessThanOrEqual(1);
      }
    }
  });

  it("light theme under the dark ink lightens (the old toward-black mix put Orange at 3.93:1)", () => {
    const strong = buildAccentTokens("#f97316", "light")["--app-accent-strong"];
    expect(relativeLuminance(hexToRgb(strong))).toBeGreaterThan(
      relativeLuminance(hexToRgb("#f97316")),
    );
  });

  it("returns null for an unparseable hex", () => {
    expect(deriveAccentStrong("nope", "light")).toBeNull();
  });
});
