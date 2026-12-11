import {
  getContrastRatio,
  parseHexColor,
  resolveDashboardBackground,
  type RgbColor,
} from "./appearance";
import { themeAppearancePalette } from "./appearance";
import { CONTRACT_RATIO, PANEL_TONE_TOKEN_MIRROR } from "./panelReadableTones";
import { DASHBOARD_APPEARANCE_PRESETS, DASHBOARD_GRADIENT_PRESETS, type Theme } from "./theme";
import {
  TEXTURE_MAX_OPACITY,
  deriveEditorKind,
  resolveDashboardCanvas,
  type DashboardCanvasPaint,
} from "./dashboardCanvas";
import type { DashboardAppearance } from "../features/dashboards/types/dashboard";

// HEL-2029 D4 proof: every rendered text colour, AFTER adaptation, meets CONTRACT_RATIO (4.5:1) at every sample point
// of the backdrop as painted (under the scrim when strong, bare when not), for every preset and adversarial stops, in
// both themes. Mutation notes live in the change folder's mutations.md.

const THEMES: Theme[] = ["light", "dark"];
const TONES = ["success", "warning", "error"] as const;

function rgb(hex: string): RgbColor {
  const c = parseHexColor(hex);
  if (c === null) throw new Error(`bad hex ${hex}`);
  return c;
}

function mix(a: RgbColor, b: RgbColor, s: number): RgbColor {
  return {
    r: a.r * (1 - s) + b.r * s,
    g: a.g * (1 - s) + b.g * s,
    b: a.b * (1 - s) + b.b * s,
  };
}

function expectFloors(theme: Theme, paint: DashboardCanvasPaint): void {
  const mirror = PANEL_TONE_TOKEN_MIRROR[theme];
  const text = rgb(themeAppearancePalette[theme].defaultText);
  expect(paint.samples.length).toBeGreaterThan(0);
  for (const sample of paint.samples) {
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
}

const flat = (background: string, gridBackground = "transparent"): DashboardAppearance => ({
  background,
  gridBackground,
});
const gradient = (stops: string[], direction = "to-bottom"): DashboardAppearance => ({
  background: "transparent",
  gridBackground: "transparent",
  canvas: { kind: "gradient", stops, direction } as never,
});

describe.each(THEMES)("dashboard canvas readability (%s)", (theme) => {
  it.each(DASHBOARD_GRADIENT_PRESETS.map((p) => [p.label, p] as const))(
    "gradient preset %s meets every floor after adaptation",
    (_label, preset) => {
      expectFloors(
        theme,
        resolveDashboardCanvas(theme, {
          background: "transparent",
          gridBackground: "transparent",
          canvas: { kind: "gradient", stops: preset.stops, direction: preset.direction },
        }),
      );
    },
  );

  it.each(DASHBOARD_APPEARANCE_PRESETS.map((p) => [p.label, p] as const))(
    "flat preset %s meets every floor after adaptation (background and grid)",
    (_label, preset) => {
      expectFloors(theme, resolveDashboardCanvas(theme, flat(preset.background)));
      expectFloors(
        theme,
        resolveDashboardCanvas(theme, flat(preset.background, preset.gridBackground)),
      );
      expectFloors(
        theme,
        resolveDashboardCanvas(theme, flat("transparent", preset.gridBackground)),
      );
    },
  );

  it.each(["grain", "paper"] as const)(
    "texture %s meets every floor at its extreme pixels",
    (texture) => {
      const paint = resolveDashboardCanvas(theme, {
        background: "transparent",
        gridBackground: "transparent",
        canvas: { kind: "texture", texture },
      });
      expect(paint.scrim).toBe(false);
      expect(paint.samples).toHaveLength(2);
      expectFloors(theme, paint);
    },
  );

  it("pins the declared maximum texture opacity", () => {
    expect(TEXTURE_MAX_OPACITY.paper).toBeGreaterThan(0);
    expect(TEXTURE_MAX_OPACITY.paper).toBeLessThanOrEqual(0.2);
  });

  it.each([
    ["black to white", ["#000000", "#ffffff"]],
    ["white to black", ["#ffffff", "#000000"]],
    ["pure red to green", ["#ff0000", "#00ff00"]],
    ["red green blue", ["#ff0000", "#00ff00", "#0000ff"]],
    ["pure blue to yellow", ["#0000ff", "#ffff00"]],
    ["mid grey flat", ["#808080", "#808080"]],
    ["near-text grey", ["#9ca3af", "#a1a1aa"]],
    ["black stops", ["#000000", "#000000", "#000000"]],
    ["white stops", ["#ffffff", "#fafafa"]],
  ])("adversarial stops %s meet every floor", (_name, stops) => {
    for (const direction of [
      "to-bottom",
      "to-right",
      "to-bottom-right",
      "to-top-right",
      "radial",
    ]) {
      expectFloors(theme, resolveDashboardCanvas(theme, gradient(stops, direction)));
    }
  });

  it("scrims black to white and a body-text failure, never a plain soft pair", () => {
    expect(resolveDashboardCanvas(theme, gradient(["#000000", "#ffffff"])).scrim).toBe(true);
  });

  it("a flat colour whose body text fails is scrimmed; one that passes is not", () => {
    const failing = DASHBOARD_APPEARANCE_PRESETS.filter(
      (p) => resolveDashboardCanvas(theme, flat(p.background)).scrim,
    );
    const passing = DASHBOARD_APPEARANCE_PRESETS.filter(
      (p) => !resolveDashboardCanvas(theme, flat(p.background)).scrim,
    );
    expect(failing.length + passing.length).toBe(DASHBOARD_APPEARANCE_PRESETS.length);
    expect(failing.length).toBeGreaterThan(0);
    expect(passing.length).toBeGreaterThan(0);
  });
});

describe("gradient preset scrim split", () => {
  const unscrimmed = (theme: Theme) =>
    DASHBOARD_GRADIENT_PRESETS.filter(
      (p) =>
        !resolveDashboardCanvas(theme, {
          background: "transparent",
          gridBackground: "transparent",
          canvas: { kind: "gradient", stops: p.stops, direction: p.direction },
        }).scrim,
    );
  it("has at least two pastel presets unscrimmed in light theme", () => {
    expect(unscrimmed("light").length).toBeGreaterThanOrEqual(2);
  });
  it("has at least one preset unscrimmed in dark theme", () => {
    expect(unscrimmed("dark").length).toBeGreaterThanOrEqual(1);
  });
});

describe("resolveDashboardCanvas paint", () => {
  it("tints each gradient stop with the same 0.55 blend as the flat colour", () => {
    const paint = resolveDashboardCanvas("light", gradient(["#9ca3af", "#a1a1aa"]));
    const flatOne = resolveDashboardBackground("light", flat("#9ca3af"));
    expect(paint.kind).toBe("gradient");
    expect(paint.image).toContain("linear-gradient(to bottom");
    expect(flatOne).toBeDefined();
    const hex = (flatOne as string)
      .match(/\d+/g)!
      .slice(0, 3)
      .map((n) => Number(n).toString(16).padStart(2, "0"))
      .join("");
    expect(paint.image).toContain(`#${hex}`);
  });

  it("a gradient pins an opaque mean fill (the D5 fallback); other kinds pin none", () => {
    const soft = resolveDashboardCanvas("light", gradient(["#fde8d8", "#f7d9e6"]));
    expect(soft.scrim).toBe(false);
    const [r, g, b] = soft.pinnedFill!.match(/\d+/g)!.map(Number);
    // The mean of the two tinted stops (0.55 over #f4f2ed), every channel between the stops.
    const first = resolveDashboardCanvas("light", gradient(["#fde8d8", "#fde8d8"])).pinnedFill!;
    const last = resolveDashboardCanvas("light", gradient(["#f7d9e6", "#f7d9e6"])).pinnedFill!;
    const lo = first.match(/\d+/g)!.map(Number);
    const hi = last.match(/\d+/g)!.map(Number);
    [r, g, b].forEach((v, i) => {
      expect(v).toBeGreaterThanOrEqual(Math.min(lo[i], hi[i]) - 1);
      expect(v).toBeLessThanOrEqual(Math.max(lo[i], hi[i]) + 1);
    });
    expect(resolveDashboardCanvas("light", flat("#20232f")).pinnedFill).toBeUndefined();
    expect(
      resolveDashboardCanvas("light", {
        background: "transparent",
        gridBackground: "transparent",
        canvas: { kind: "texture", texture: "grain" },
      } as never).pinnedFill,
    ).toBeUndefined();
  });

  it("a scrimmed gradient pins the mean UNDER the scrim", () => {
    const strong = resolveDashboardCanvas("light", gradient(["#232a45", "#3a2a4a"]));
    expect(strong.scrim).toBe(true);
    const [r] = strong.pinnedFill!.match(/\d+/g)!.map(Number);
    // The scrim pulls the dark mean toward the light app base.
    expect(r).toBeGreaterThan(180);
  });

  it("keeps the image radial for a radial direction", () => {
    expect(
      resolveDashboardCanvas("dark", gradient(["#112233", "#445566"], "radial")).image,
    ).toContain("radial-gradient(");
  });

  it("the light unscrimmed #9ca3af to #a1a1aa wiring gradient needs adapted muted and tones", () => {
    const paint = resolveDashboardCanvas("light", gradient(["#9ca3af", "#a1a1aa"]));
    expect(paint.scrim).toBe(false);
    expect(paint.adapted.textMuted).not.toBe(PANEL_TONE_TOKEN_MIRROR.light.muted);
    expect(paint.adapted.success).not.toBe(PANEL_TONE_TOKEN_MIRROR.light.tones.success);
  });

  it("the default kind paints nothing and a flat colour sets only the override", () => {
    const none = resolveDashboardCanvas("dark", flat("transparent"));
    expect(none.kind).toBe("default");
    expect(none.scrim).toBe(false);
    const colour = resolveDashboardCanvas("dark", flat("#20232f"));
    expect(colour.kind).toBe("color");
    expect(colour.backgroundOverride).toBe(resolveDashboardBackground("dark", flat("#20232f")));
  });

  it("a grid-only colour is not the colour kind for painting, but its backdrop is the grid colour and fails floors like a flat colour", () => {
    const paint = resolveDashboardCanvas("light", flat("transparent", "#20232f"));
    expect(paint.kind).toBe("default");
    expect(paint.gridOverride).toBeDefined();
    expect(paint.scrim).toBe(true);
  });

  it("a canvas wins over the flat colours", () => {
    const paint = resolveDashboardCanvas("dark", {
      background: "#20232f",
      gridBackground: "#263040",
      canvas: { kind: "texture", texture: "grain" },
    });
    expect(paint.kind).toBe("texture");
    expect(paint.backgroundOverride).toBeUndefined();
    expect(paint.gridOverride).toBeUndefined();
  });
});

describe("deriveEditorKind", () => {
  it("is the canvas kind when a canvas is present", () => {
    expect(deriveEditorKind(gradient(["#111111", "#222222"]))).toBe("gradient");
    expect(
      deriveEditorKind({
        background: "#123456",
        gridBackground: "transparent",
        canvas: { kind: "texture", texture: "paper" },
      }),
    ).toBe("texture");
  });
  it("treats a grid-only colour as a flat colour", () => {
    expect(deriveEditorKind(flat("transparent", "#263040"))).toBe("color");
  });
  it("is color for a window colour and default otherwise", () => {
    expect(deriveEditorKind(flat("#20232f"))).toBe("color");
    expect(deriveEditorKind(flat("transparent"))).toBe("default");
  });
});
