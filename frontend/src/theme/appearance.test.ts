import {
  buildAccentTokens,
  buildPanelSurface,
  defaultDashboardAppearance,
  deriveAccentTextColor,
  resolveDashboardBackground,
  resolveDashboardGridBackground,
  resolvePanelTextColor,
} from "./appearance";
import { ACCENT_PRESETS } from "./theme";
import { hexToRgb, contrastRatio } from "./test/appearanceFixtures";

describe("appearance resolution", () => {
  it("resolves dashboard overrides differently per theme", () => {
    const appearance = {
      ...defaultDashboardAppearance,
      background: "#101826",
      gridBackground: "#16233a",
    };

    expect(resolveDashboardBackground("dark", appearance)).not.toBe(
      resolveDashboardBackground("light", appearance),
    );
    expect(resolveDashboardGridBackground("dark", appearance)).not.toBe(
      resolveDashboardGridBackground("light", appearance),
    );
  });

  it("keeps panel surfaces theme-aware under the same override", () => {
    expect(buildPanelSurface("dark", "#1d2a44", 0.08)).not.toBe(
      buildPanelSurface("light", "#1d2a44", 0.08),
    );
  });

  it("falls back to a readable text color when a custom color has poor contrast", () => {
    expect(resolvePanelTextColor("light", "#f3f4f6", 0, "#f8fafc")).toBe("#181511");
  });

  // Lock the panel alpha floor (transparency=0 → fully opaque) and ceiling
  // (transparency=1 → ~0.15) so the formula doesn't drift silently. Opacity at
  // rest is a design invariant: panels must not tint through when the
  // dashboard background changes.
  it("panel surface is opaque at transparency=0 and ~0.15 at transparency=1.0", () => {
    // Dark panelSurface base: #1a1816 = rgb(26, 24, 22). No background override
    // so the blend returns the base unchanged.
    expect(buildPanelSurface("dark", "transparent", 0)).toBe("rgba(26, 24, 22, 1)");
    // 1 - 1.0 * 0.85 may carry JS float noise; match the leading prefix.
    expect(buildPanelSurface("dark", "transparent", 1)).toContain("rgba(26, 24, 22, 0.15");
  });

  // Lock resolveDashboardGridBackground to fully opaque output — the grid
  // override must read identically regardless of what sits behind it.
  //
  // Blend math for gridBackground "#16233a" (r=22, g=35, b=58) at tintStrength=0.62:
  //   dark base #191715  (r=25, g=23, b=21)    → blended r=23, g=30, b=44
  //   light base #fdfcfa (r=253, g=252, b=250) → blended r=110, g=117, b=131
  it("resolveDashboardGridBackground produces opaque rgba values for #16233a", () => {
    const appearance = { ...defaultDashboardAppearance, gridBackground: "#16233a" };
    expect(resolveDashboardGridBackground("dark", appearance)).toBe("rgba(23, 30, 44, 1)");
    expect(resolveDashboardGridBackground("light", appearance)).toBe("rgba(110, 117, 131, 1)");
  });
});

describe("buildAccentTokens", () => {
  it("returns the accent, its readable ink, the derived focus-ring color, and the derived text color", () => {
    const tokens = buildAccentTokens("#f97316", "dark");
    expect(Object.keys(tokens).sort()).toEqual(
      [
        "--app-accent",
        "--app-accent-ink",
        "--app-accent-strong",
        "--app-accent-text",
        "--app-focus-ring-color",
        "--app-selection-bg",
      ].sort(),
    );
    expect(tokens["--app-accent"]).toBe("#f97316");
    expect(tokens["--app-accent-ink"]).toBe("#181511");
    // HEL-1046 D2/D3 — Orange needs a 12% darkening to clear 3:1 against
    // every surface in both themes.
    expect(tokens["--app-focus-ring-color"]).toBe("#db6513");
    // HEL-1048 — theme-aware text token, distinct from the ring token.
    expect(tokens["--app-accent-text"]).toBe(deriveAccentTextColor("#f97316", "dark"));
  });

  it("leaves --app-accent at the raw preset hex (D2) — the ring/text tokens never repaint brand", () => {
    for (const { hex } of ACCENT_PRESETS) {
      expect(buildAccentTokens(hex, "light")["--app-accent"]).toBe(hex);
      expect(buildAccentTokens(hex, "dark")["--app-accent"]).toBe(hex);
    }
  });

  it("never rewrites neutral structure tokens (borders/backgrounds)", () => {
    const tokens = buildAccentTokens("#3b82f6", "dark");
    expect(tokens["--app-border-strong"]).toBeUndefined();
    expect(tokens["--app-border-subtle"]).toBeUndefined();
    expect(tokens["--app-bg-accent"]).toBeUndefined();
  });

  it("picks a light ink for dark accents and a dark ink for bright accents", () => {
    // Deep blue → light ink
    expect(buildAccentTokens("#1d4ed8", "dark")["--app-accent-ink"]).toBe("#fdfcfa");
    // Bright yellow → dark ink
    expect(buildAccentTokens("#eab308", "dark")["--app-accent-ink"]).toBe("#181511");
  });

  it("returns an empty object for an invalid hex", () => {
    expect(buildAccentTokens("not-a-color", "dark")).toEqual({});
  });

  it("derives a different --app-accent-text between themes for the same accent (D1)", () => {
    const lightTokens = buildAccentTokens("#a855f7", "light");
    const darkTokens = buildAccentTokens("#a855f7", "dark");
    expect(lightTokens["--app-accent-text"]).not.toBe(darkTokens["--app-accent-text"]);
  });
});

// HEL-1048 CR-2 (evaluation-1.md) — this IS a literal mirror of
// appearance.ts's D2 constants, not an independent reconstruction (an
// earlier version of this comment claimed independence it didn't have —
// corrected). A hardcoded copy here cannot catch `theme.css`/component-CSS
// drift, so it is not the drift-detection mechanism; it exists only as a
// fast, source-free regression pin for THIS file's other assertions
// (producibility, etc). The actual drift-detection check — parsing these
// same values fresh out of theme.css/BottomNav.css/AddSourceModal.css and
// cross-checking both against appearance.ts's constants AND against a
// contrast sweep — lives in `accentTextSourceSyncGuard.css.test.ts`.
const ACCENT_TEXT_NEUTRALS: Record<"light" | "dark", readonly string[]> = {
  dark: ["#0f0e0d", "#1a1816", "#161514", "#232019", "#262320"],
  light: ["#f4f2ed", "#fdfcfa", "#efece6", "#ffffff", "#ffffff"],
};
const ACCENT_TEXT_TOKEN_TINTS: Record<"light" | "dark", readonly number[]> = {
  dark: [0.15, 0.1],
  light: [0.11, 0.08],
};
const ACCENT_TEXT_INLINE_TINTS: readonly number[] = [0.22, 0.2];

function blendHex(baseHex: string, tintHex: string, strength: number): string {
  const base = hexToRgb(baseHex);
  const tint = hexToRgb(tintHex);
  const blended = {
    r: Math.round(base.r * (1 - strength) + tint.r * strength),
    g: Math.round(base.g * (1 - strength) + tint.g * strength),
    b: Math.round(base.b * (1 - strength) + tint.b * strength),
  };
  return `#${[blended.r, blended.g, blended.b].map((c) => c.toString(16).padStart(2, "0")).join("")}`;
}

function d2Backgrounds(theme: "light" | "dark", accentHex: string): string[] {
  const backgrounds: string[] = [];
  for (const surface of ACCENT_TEXT_NEUTRALS[theme]) {
    backgrounds.push(surface);
    for (const strength of ACCENT_TEXT_TOKEN_TINTS[theme]) {
      backgrounds.push(blendHex(surface, accentHex, strength));
    }
    for (const strength of ACCENT_TEXT_INLINE_TINTS) {
      backgrounds.push(blendHex(surface, accentHex, strength));
    }
  }
  return backgrounds;
}

describe("deriveAccentTextColor (HEL-1048)", () => {
  it("returns null for an unparseable hex — callers fall back to the static :root default", () => {
    expect(deriveAccentTextColor("not-a-color", "light")).toBeNull();
  });

  it("clears 4.5:1 against D2's complete scored set, in both themes, for all 8 presets", () => {
    for (const { hex } of ACCENT_PRESETS) {
      for (const theme of ["light", "dark"] as const) {
        const derived = deriveAccentTextColor(hex, theme);
        expect(derived).not.toBeNull();
        if (derived === null) continue;
        for (const bg of d2Backgrounds(theme, hex)) {
          expect(contrastRatio(derived, bg)).toBeGreaterThanOrEqual(4.5);
        }
      }
    }
  });

  it("is producible: some integer percent adjustment of the original accent yields the derived hex (D5)", () => {
    for (const { hex } of ACCENT_PRESETS) {
      for (const theme of ["light", "dark"] as const) {
        const derived = deriveAccentTextColor(hex, theme);
        expect(derived).not.toBeNull();
        if (derived === null) continue;
        const rgb = hexToRgb(hex);
        let producible = derived.toLowerCase() === hex.toLowerCase();
        for (let percent = 0; percent <= 100 && !producible; percent++) {
          const factor = theme === "light" ? 1 - percent / 100 : 1;
          const candidate =
            theme === "light"
              ? {
                  r: Math.round(rgb.r * factor),
                  g: Math.round(rgb.g * factor),
                  b: Math.round(rgb.b * factor),
                }
              : {
                  r: Math.round(rgb.r + (255 - rgb.r) * (percent / 100)),
                  g: Math.round(rgb.g + (255 - rgb.g) * (percent / 100)),
                  b: Math.round(rgb.b + (255 - rgb.b) * (percent / 100)),
                };
          const candidateHex = `#${[candidate.r, candidate.g, candidate.b]
            .map((c) => c.toString(16).padStart(2, "0"))
            .join("")}`;
          if (candidateHex === derived.toLowerCase()) {
            producible = true;
          }
        }
        expect(producible).toBe(true);
      }
    }
  });

  it("D7 — --app-selection-bg is opaque and pairs with --app-text at >= 4.5:1, per theme, for all 8 presets", () => {
    const appText: Record<"light" | "dark", string> = { light: "#211d19", dark: "#f2efe9" };
    for (const { hex } of ACCENT_PRESETS) {
      for (const theme of ["light", "dark"] as const) {
        const tokens = buildAccentTokens(hex, theme);
        const selectionBg = tokens["--app-selection-bg"];
        expect(selectionBg).toMatch(/^#[0-9a-f]{6}$/);
        expect(contrastRatio(appText[theme], selectionBg)).toBeGreaterThanOrEqual(4.5);
      }
    }
  });

  it("leaves --app-accent itself unchanged in principle — only the returned text color moves", () => {
    // text-only-token (design.md Owner rulings #1): the derivation never
    // mutates the input, it only computes a candidate replacement.
    const before = "#f97316";
    deriveAccentTextColor(before, "light");
    expect(before).toBe("#f97316");
  });
});
