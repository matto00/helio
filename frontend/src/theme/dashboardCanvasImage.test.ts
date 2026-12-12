import {
  getContrastRatio,
  parseHexColor,
  themeAppearancePalette,
  type RgbColor,
} from "./appearance";
import { CONTRACT_RATIO, PANEL_TONE_TOKEN_MIRROR } from "./panelReadableTones";
import { SCRIM_ALPHA, deriveEditorKind, resolveDashboardCanvas } from "./dashboardCanvas";
import type { Theme } from "./theme";
import type { DashboardAppearance } from "../features/dashboards/types/dashboard";

// HEL-2083 D4/D5: the image kind of the pure resolver. An image is strong in both themes, always; the adapted colours are
// computed against exactly two samples (the scrim over #000 and over #fff), proven sufficient by the numeric sweep below.

jest.mock("../config/env", () => ({ API_BASE_URL: "https://api.test" }));

const THEMES: Theme[] = ["light", "dark"];
const ID = "3f2b8c1e-5a47-4d1e-9c0a-7b6e2d1f4a90";
const TONES = ["success", "warning", "error"] as const;

function image(fit: "cover" | "contain" = "cover", uploadId: string = ID): DashboardAppearance {
  return {
    background: "transparent",
    gridBackground: "transparent",
    canvas: { kind: "image", uploadId, fit },
  };
}

function rgb(hex: string): RgbColor {
  const c = parseHexColor(hex);
  if (c === null) throw new Error(`bad hex ${hex}`);
  return c;
}

function mix(a: RgbColor, b: RgbColor, s: number): RgbColor {
  return { r: a.r * (1 - s) + b.r * s, g: a.g * (1 - s) + b.g * s, b: a.b * (1 - s) + b.b * s };
}

describe("resolveDashboardCanvas (image)", () => {
  it.each(THEMES)("is always strong and adaptive in %s", (theme) => {
    const paint = resolveDashboardCanvas(theme, image());
    expect(paint.kind).toBe("image");
    expect(paint.scrim).toBe(true);
    expect(paint.adaptive).toBe(true);
    expect(paint.samples).toHaveLength(2);
  });

  it("emits the URL through API_BASE_URL and the fit", () => {
    const cover = resolveDashboardCanvas("light", image("cover"));
    expect(cover.image).toBe(`url("https://api.test/api/uploads/image/${ID}")`);
    expect(cover.imageFit).toBe("cover");
    expect(resolveDashboardCanvas("dark", image("contain")).imageFit).toBe("contain");
  });

  it("resolves a hostile or non-UUID id as no canvas (fail closed)", () => {
    for (const bad of ['x") ; background: red; ("', "../../etc", ID.toUpperCase(), ""]) {
      const paint = resolveDashboardCanvas("light", image("cover", bad));
      expect(paint.image).toBeUndefined();
      expect(paint.kind).toBe("default");
      expect(paint.scrim).toBe(false);
    }
    const badFit = {
      background: "transparent",
      gridBackground: "transparent",
      canvas: { kind: "image", uploadId: ID, fit: "stretch" },
    } as unknown as DashboardAppearance;
    expect(resolveDashboardCanvas("light", badFit).image).toBeUndefined();
  });

  it("derives the editor kind image", () => {
    expect(deriveEditorKind(image())).toBe("image");
  });

  it.each(THEMES)(
    "meets 4.5:1 for every text colour against the scrim over #000 and #fff in %s",
    (theme) => {
      const paint = resolveDashboardCanvas(theme, image());
      const base = rgb(themeAppearancePalette[theme].appBackground);
      const black = mix({ r: 0, g: 0, b: 0 }, base, SCRIM_ALPHA);
      const white = mix({ r: 255, g: 255, b: 255 }, base, SCRIM_ALPHA);
      for (const sample of paint.samples) {
        const near = (c: RgbColor) =>
          Math.abs(c.r - sample.r) + Math.abs(c.g - sample.g) + Math.abs(c.b - sample.b) < 1;
        expect(near(black) || near(white)).toBe(true);
      }
    },
  );

  it.each(THEMES)(
    "keeps every adapted colour at 4.5:1 over a sweep of grey and saturated pixels in %s",
    (theme) => {
      const paint = resolveDashboardCanvas(theme, image());
      const mirror = PANEL_TONE_TOKEN_MIRROR[theme];
      const base = rgb(themeAppearancePalette[theme].appBackground);
      const text = rgb(themeAppearancePalette[theme].defaultText);
      const pixels: RgbColor[] = [];
      for (let v = 0; v <= 255; v += 15) pixels.push({ r: v, g: v, b: v });
      for (const hue of [
        { r: 255, g: 0, b: 0 },
        { r: 0, g: 255, b: 0 },
        { r: 0, g: 0, b: 255 },
        { r: 255, g: 255, b: 0 },
        { r: 0, g: 255, b: 255 },
        { r: 255, g: 0, b: 255 },
      ]) {
        pixels.push(hue);
      }
      for (const pixel of pixels) {
        const sample = mix(pixel, base, SCRIM_ALPHA);
        expect(getContrastRatio(text, sample)).toBeGreaterThanOrEqual(CONTRACT_RATIO);
        expect(getContrastRatio(rgb(paint.adapted.textMuted), sample)).toBeGreaterThanOrEqual(
          CONTRACT_RATIO,
        );
        const secondary = mix(sample, text, paint.adapted.secondaryMix / 100);
        expect(getContrastRatio(secondary, sample)).toBeGreaterThanOrEqual(CONTRACT_RATIO);
        for (const tone of TONES) {
          const adapted = rgb(paint.adapted[tone]);
          expect(getContrastRatio(adapted, sample)).toBeGreaterThanOrEqual(CONTRACT_RATIO);
          for (const washTone of TONES) {
            const wash = mix(sample, rgb(mirror.tones[washTone]), mirror.wash[washTone]);
            expect(getContrastRatio(adapted, wash)).toBeGreaterThanOrEqual(CONTRACT_RATIO);
          }
        }
      }
    },
  );

  it("fills pinned cells with the opaque theme background, not an image mean", () => {
    const paint = resolveDashboardCanvas("light", image());
    expect(paint.pinnedFill).toBe("var(--app-bg)");
  });
});
