import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import type { Locator, Page } from "@playwright/test";
import { NONE, parseCssColor, type Appearance, type Rgb } from "./hel2029-backgrounds";

// The gradient presets are read from the app's own source, not retyped: importing `theme.ts` would pull the whole app's
// type graph (and `import.meta.env`) into the e2e type-check, and e2e does not import app code. The parse fails loudly
// if the declaration's shape changes.
interface GradientPreset {
  label: string;
  stops: string[];
  direction: string;
}

function readGradientPresets(): GradientPreset[] {
  const source = readFileSync(resolve(__dirname, "../../frontend/src/theme/theme.ts"), "utf8");
  const block = /DASHBOARD_GRADIENT_PRESETS[^=]*=\s*\[([\s\S]*?)\n\];/.exec(source);
  if (block === null) throw new Error("DASHBOARD_GRADIENT_PRESETS declaration not found");
  const entries = [
    ...block[1].matchAll(
      /\{\s*label:\s*"([^"]+)",\s*stops:\s*\[([^\]]+)\],\s*direction:\s*"([^"]+)"\s*\}/g,
    ),
  ];
  const presets = entries.map((m) => ({
    label: m[1],
    stops: [...m[2].matchAll(/"(#[0-9a-fA-F]{6})"/g)].map((s) => s[1]),
    direction: m[3],
  }));
  if (presets.length < 8 || presets.some((p) => p.stops.length < 2)) {
    throw new Error(`gradient preset parse looks wrong: ${JSON.stringify(presets)}`);
  }
  return presets;
}

const DASHBOARD_GRADIENT_PRESETS = readGradientPresets();

// HEL-2103: the matrix and the rendered-pixel measurement behind the panel-list error banner spec.

export type CanvasKind = "color" | "gradient" | "texture" | "image" | null;

export interface Cell {
  name: string;
  /** The `data-dashboard-canvas` value the shell must carry (`null`: the attribute is absent). */
  canvas: CanvasKind;
  appearance: Appearance;
  /** True for a cell whose contrast the spec asserts; false records the figures only (a follow-up candidate). */
  assert: boolean;
  /** An image cell: its appearance gets the uploaded image's id. */
  image?: Rgb;
}

const transparent = { background: "transparent", gridBackground: "transparent" };

function gradient(stops: string[], direction: string): Appearance {
  return { ...transparent, canvas: { kind: "gradient", stops, direction } };
}

export const DEFAULT_CELL: Cell = { name: "default", canvas: null, appearance: NONE, assert: true };

export const PRESET_CELLS: Cell[] = DASHBOARD_GRADIENT_PRESETS.map((p) => ({
  name: `preset-${p.label.toLowerCase().replace(/ /g, "-")}`,
  canvas: "gradient",
  appearance: gradient(p.stops, p.direction),
  assert: true,
}));

export const WORST_GRADIENT: Cell = {
  name: "worst-black-to-white",
  canvas: "gradient",
  appearance: gradient(["#000000", "#ffffff"], "to-bottom"),
  assert: true,
};

export const TEXTURE_CELLS: Cell[] = (["grain", "paper"] as const).map((texture) => ({
  name: `texture-${texture}`,
  canvas: "texture",
  appearance: { ...transparent, canvas: { kind: "texture", texture } },
  assert: true,
}));

export const COLOR_CELLS: Cell[] = [
  {
    name: "color-dark",
    canvas: "color",
    appearance: { background: "#111827", gridBackground: "#1f2937" },
    assert: true,
  },
  {
    name: "color-saturated",
    canvas: "color",
    appearance: { background: "#ff2d6f", gridBackground: "#ff6b9a" },
    assert: true,
  },
];

/** Black first: the spec compares the canvas painted behind the white one against it. */
const IMAGE_CELLS: Cell[] = (
  [
    ["image-black", [4, 4, 4]],
    ["image-white", [251, 251, 251]],
  ] as const
).map(([name, pixel]) => ({
  name,
  canvas: "image",
  appearance: NONE,
  assert: true,
  image: [...pixel],
}));

/** A dashboard with only a grid colour has no canvas (HEL-2120 asserts it; the banner spec does not use it). */
export const GRID_ONLY_CELL: Cell = {
  name: "grid-colour-only",
  canvas: null,
  appearance: { background: "transparent", gridBackground: "#ff2d6f" },
  assert: false,
};

// The fix paints one solid plate whatever the canvas, so one case of each kind of background is enough. Each group is
// one test (one user): at most six reloads, to stay inside the per-user request budget.
// The phone case is the background that fails WITHOUT the plate in that theme, so it can fail: black-to-white does in
// light (1.49:1) but not in dark (5.05:1), where the saturated colour does (1.81:1) (HEL-2299).
export const GROUPS: { name: string; width: number; cells: Cell[]; darkCells?: Cell[] }[] = [
  {
    name: "every background kind",
    width: 1280,
    cells: [DEFAULT_CELL, WORST_GRADIENT, TEXTURE_CELLS[0], COLOR_CELLS[1], ...IMAGE_CELLS],
  },
  { name: "worst background", width: 390, cells: [WORST_GRADIENT], darkCells: [COLOR_CELLS[1]] },
];

export interface PatchStats {
  count: number;
  min: Rgb;
  p5: Rgb;
  max: Rgb;
  mean: Rgb;
  /** The largest per-channel max-min across the whole patch: 0 for a uniform patch. */
  spread: number;
}

/** The banner's top padding band, directly above the text: clear of the border and the rounded corners. */
export async function bannerBand(
  banner: Locator,
): Promise<{ x: number; y: number; width: number; height: number }> {
  await banner.scrollIntoViewIfNeeded();
  const box = (await banner.boundingBox())!;
  const { border, radius } = await banner.evaluate((el) => {
    const cs = getComputedStyle(el);
    return {
      border: parseFloat(cs.borderTopWidth),
      radius: parseFloat(cs.borderTopLeftRadius),
    };
  });
  return {
    x: Math.ceil(box.x + radius + 2),
    y: Math.ceil(box.y + border + 2),
    width: Math.floor(box.width - 2 * radius - 4),
    height: 8,
  };
}

/** Per-pixel statistics of a screenshot region, by relative luminance (decoded in the page). */
export async function patchStats(
  page: Page,
  clip: { x: number; y: number; width: number; height: number },
): Promise<PatchStats> {
  const png = (await page.screenshot({ clip })).toString("base64");
  return page.evaluate(async (b64) => {
    const img = new Image();
    img.src = `data:image/png;base64,${b64}`;
    await img.decode();
    const canvas = document.createElement("canvas");
    canvas.width = img.width;
    canvas.height = img.height;
    const ctx = canvas.getContext("2d")!;
    ctx.drawImage(img, 0, 0);
    const d = ctx.getImageData(0, 0, img.width, img.height).data;
    const f = (v: number) => {
      const s = v / 255;
      return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
    };
    const px: { rgb: [number, number, number]; l: number }[] = [];
    const sum = [0, 0, 0];
    const lo = [255, 255, 255];
    const hi = [0, 0, 0];
    for (let i = 0; i < d.length; i += 4) {
      const rgb: [number, number, number] = [d[i], d[i + 1], d[i + 2]];
      px.push({ rgb, l: 0.2126 * f(rgb[0]) + 0.7152 * f(rgb[1]) + 0.0722 * f(rgb[2]) });
      for (let c = 0; c < 3; c++) {
        sum[c] += rgb[c];
        lo[c] = Math.min(lo[c], rgb[c]);
        hi[c] = Math.max(hi[c], rgb[c]);
      }
    }
    px.sort((a, b) => a.l - b.l);
    const n = px.length;
    return {
      count: n,
      min: px[0].rgb,
      p5: px[Math.floor(n * 0.05)].rgb,
      max: px[n - 1].rgb,
      mean: [sum[0] / n, sum[1] / n, sum[2] / n] as [number, number, number],
      spread: Math.max(hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2]),
    };
  }, png);
}

/** The banner's computed `--app-error-surface`, resolved through a probe element (the custom property's own value is
 *  unresolved `color-mix()` text). */
export async function resolvedErrorSurface(banner: Locator): Promise<string> {
  return banner.evaluate((el) => {
    const probe = document.createElement("div");
    probe.style.backgroundColor = "var(--app-error-surface)";
    el.parentElement!.appendChild(probe);
    const value = getComputedStyle(probe).backgroundColor;
    probe.remove();
    return value;
  });
}

export async function textColors(banner: Locator): Promise<Record<string, Rgb>> {
  const read = async (loc: Locator) =>
    parseCssColor(await loc.evaluate((el) => getComputedStyle(el).color));
  return {
    text: await read(banner.locator(".status-message__text")),
    icon: await read(banner.locator(".status-message__icon")),
    retry: await read(banner.getByRole("button", { name: /retry/i })),
  };
}
