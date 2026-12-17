import fs from "fs";
import path from "path";

import {
  AppearanceStorageKey,
  DENSITIES,
  DEFAULT_APPEARANCE,
  CANVAS_STYLES,
  MOTION_LEVELS,
  TYPE_STYLES,
  applyAppearanceAttributes,
  clearAppearanceCache,
  effectiveMotion,
  readAppearanceCache,
  resolveAppearance,
  writeAppearanceCache,
} from "./appearancePrefs";

const root = document.documentElement;

function resetRoot() {
  delete root.dataset.typeStyle;
  delete root.dataset.density;
  delete root.dataset.motion;
  delete root.dataset.canvas;
}

function mockOsReduce(matches: boolean) {
  window.matchMedia = jest.fn().mockReturnValue({ matches }) as typeof window.matchMedia;
}

describe("appearancePrefs", () => {
  const originalMatchMedia = window.matchMedia;
  beforeEach(() => {
    window.localStorage.clear();
    resetRoot();
  });
  afterEach(() => {
    window.matchMedia = originalMatchMedia;
  });

  it("resolves absent or invalid values to defaults, with motion null = follow the OS", () => {
    expect(resolveAppearance({})).toEqual(DEFAULT_APPEARANCE);
    expect(
      resolveAppearance({ typeStyle: "comic", density: 3, motion: "slow", canvas: "wash" }),
    ).toEqual(DEFAULT_APPEARANCE);
    expect(DEFAULT_APPEARANCE.canvas).toBe("plain");
    expect(
      resolveAppearance({ typeStyle: "serif", density: "compact", motion: "off", canvas: "tonal" }),
    ).toEqual({
      typeStyle: "serif",
      density: "compact",
      motion: "off",
      canvas: "tonal",
    });
  });

  it("always writes data-type-style and data-density, and data-motion only for a saved choice", () => {
    applyAppearanceAttributes({
      typeStyle: "mono",
      density: "compact",
      motion: null,
      canvas: "plain",
    });
    expect(root.dataset.typeStyle).toBe("mono");
    expect(root.dataset.density).toBe("compact");
    expect(root.hasAttribute("data-motion")).toBe(false);

    applyAppearanceAttributes({
      typeStyle: "sans",
      density: "comfortable",
      motion: "subtle",
      canvas: "plain",
    });
    expect(root.dataset.motion).toBe("subtle");
    applyAppearanceAttributes(DEFAULT_APPEARANCE);
    expect(root.hasAttribute("data-motion")).toBe(false);
  });

  it("round-trips the cache and tolerates corrupt JSON", () => {
    writeAppearanceCache({
      typeStyle: "serif",
      density: "compact",
      motion: "full",
      canvas: "plain",
    });
    expect(readAppearanceCache()).toEqual({
      typeStyle: "serif",
      density: "compact",
      motion: "full",
      canvas: "plain",
    });
    window.localStorage.setItem(AppearanceStorageKey, "{not json");
    expect(readAppearanceCache()).toEqual(DEFAULT_APPEARANCE);
    window.localStorage.setItem(AppearanceStorageKey, "null");
    expect(readAppearanceCache()).toEqual(DEFAULT_APPEARANCE);
    writeAppearanceCache({
      typeStyle: "mono",
      density: "comfortable",
      motion: null,
      canvas: "plain",
    });
    clearAppearanceCache();
    expect(window.localStorage.getItem(AppearanceStorageKey)).toBeNull();
  });

  describe("effectiveMotion precedence (DESIGN.md §10)", () => {
    it("no saved choice: OS reduce = off, otherwise full", () => {
      mockOsReduce(true);
      expect(effectiveMotion()).toBe("off");
      mockOsReduce(false);
      expect(effectiveMotion()).toBe("full");
    });

    it.each(MOTION_LEVELS)("an explicit saved %s beats the OS reduce setting", (level) => {
      mockOsReduce(true);
      root.dataset.motion = level;
      expect(effectiveMotion()).toBe(level);
    });
  });

  // The inline script in app.html cannot import this module, so its key and value sets are pinned here: a drift
  // (renamed key, new enum value on one side only) fails this test instead of silently flashing the default.
  describe("app.html pre-paint script", () => {
    const html = fs.readFileSync(path.join(__dirname, "../../app.html"), "utf-8");
    // Parsed with a real HTML parser (jsdom's DOMParser), never a regex over tags. The inline pre-paint script is
    // the <script> with no `src` (never the type="module" entry tag).
    const inlineScripts = [
      ...new DOMParser().parseFromString(html, "text/html").querySelectorAll("script:not([src])"),
    ];
    // HEL-1859: the font stylesheet's `onload` attribute became a second inline script (a handler attribute is blocked
    // by the content policy), so the pre-paint script is the inline script that reads the appearance key.
    const prePaint = inlineScripts.filter((s) => (s.textContent ?? "").includes("localStorage"));
    const script = prePaint[0]?.textContent ?? "";

    it("has exactly one inline pre-paint script in the source (the stylesheet-promotion script is inserted at build time)", () => {
      expect(prePaint).toHaveLength(1);
      expect(inlineScripts).toHaveLength(1);
      expect(html).toContain("<!-- @font-promote -->");
      expect(script).not.toBe("");
    });

    it("reads the same storage key and the same value sets as this module", () => {
      expect(script).toContain(`"${AppearanceStorageKey}"`);
      for (const [name, values] of [
        ["typeStyle", TYPE_STYLES],
        ["density", DENSITIES],
        ["motion", MOTION_LEVELS],
        ["canvas", CANVAS_STYLES],
      ] as const) {
        const literal = `[${values.map((v) => `"${v}"`).join(", ")}].indexOf(c.${name})`;
        expect(script).toContain(literal);
      }
    });

    function runScript() {
      new Function(script)();
    }

    it("applies a valid cache before React runs", () => {
      window.localStorage.setItem(
        AppearanceStorageKey,
        JSON.stringify({ typeStyle: "serif", density: "compact", motion: "off", canvas: "grain" }),
      );
      runScript();
      expect(root.dataset).toMatchObject({
        typeStyle: "serif",
        density: "compact",
        motion: "off",
        canvas: "grain",
      });
    });

    it("ignores invalid values and corrupt JSON (no throw, no attributes)", () => {
      window.localStorage.setItem(
        AppearanceStorageKey,
        JSON.stringify({ typeStyle: "comic", density: "tiny", motion: "slow", canvas: "wash" }),
      );
      expect(runScript).not.toThrow();
      expect(root.hasAttribute("data-type-style")).toBe(false);
      expect(root.hasAttribute("data-density")).toBe(false);
      expect(root.hasAttribute("data-motion")).toBe(false);
      expect(root.hasAttribute("data-canvas")).toBe(false);
      window.localStorage.setItem(AppearanceStorageKey, "{{{");
      expect(runScript).not.toThrow();
    });

    it("loads JetBrains Mono weight 700 in BOTH font links (D3)", () => {
      const matches = html.match(/JetBrains\+Mono:ital,wght@0,400;0,500;0,600;0,700;1,400/g);
      expect(matches).toHaveLength(2);
    });
  });
});
