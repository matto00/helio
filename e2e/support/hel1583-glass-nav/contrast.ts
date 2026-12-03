import { type Page } from "@playwright/test";
import { type Box } from "./basics";

// ---- pixels ---------------------------------------------------------------------------------------------------------

export type Rgb = [number, number, number];
export interface Grab {
  data: number[];
  width: number;
  height: number;
  originX: number;
  originY: number;
}

/** Screenshot of the nav (plus a margin) decoded to RGBA in the page. */
export async function grabNav(page: Page, margin = 8): Promise<Grab> {
  const nav = await page.locator(".bottom-nav").boundingBox();
  if (nav === null) throw new Error("no nav box");
  const originX = Math.max(0, Math.floor(nav.x - margin));
  const originY = Math.max(0, Math.floor(nav.y - margin));
  const clip = {
    x: originX,
    y: originY,
    width: Math.ceil(nav.width + 2 * margin),
    height: Math.ceil(nav.height + 2 * margin),
  };
  const png = (await page.screenshot({ clip })).toString("base64");
  const data = await page.evaluate(async (b64) => {
    const img = new Image();
    img.src = `data:image/png;base64,${b64}`;
    await img.decode();
    const canvas = document.createElement("canvas");
    canvas.width = img.width;
    canvas.height = img.height;
    const ctx = canvas.getContext("2d")!;
    ctx.drawImage(img, 0, 0);
    return {
      data: Array.from(ctx.getImageData(0, 0, img.width, img.height).data),
      w: img.width,
      h: img.height,
    };
  }, png);
  return { data: data.data, width: data.w, height: data.h, originX, originY };
}

export function px(grab: Grab, x: number, y: number): Rgb {
  const cx = Math.min(grab.width - 1, Math.max(0, Math.round(x - grab.originX)));
  const cy = Math.min(grab.height - 1, Math.max(0, Math.round(y - grab.originY)));
  const i = (cy * grab.width + cx) * 4;
  return [grab.data[i], grab.data[i + 1], grab.data[i + 2]];
}

export function lum([r, g, b]: Rgb): number {
  const f = (v: number) => {
    const c = v / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
}

export function contrast(a: Rgb, b: Rgb): number {
  const la = lum(a);
  const lb = lum(b);
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
}

export function mean(colors: Rgb[]): Rgb {
  const n = colors.length;
  return [0, 1, 2].map((k) => Math.round(colors.reduce((s, c) => s + c[k], 0) / n)) as Rgb;
}

/** Ink of a glyph/label inside `box`: the pixel farthest (by contrast) from the background, which is the box's
 *  corner-region mean (the surface the glyph sits on). Returns the glyph-vs-surface contrast. */
export function inkContrast(grab: Grab, box: Box): number {
  const corners: Rgb[] = [];
  for (const [x, y] of [
    [box.left + 1, box.top + 1],
    [box.right - 2, box.top + 1],
    [box.left + 1, box.bottom - 2],
    [box.right - 2, box.bottom - 2],
  ]) {
    corners.push(px(grab, x, y));
  }
  const surface = mean(corners);
  let best = 1;
  for (let y = Math.floor(box.top); y < Math.ceil(box.bottom); y += 1) {
    for (let x = Math.floor(box.left); x < Math.ceil(box.right); x += 1) {
      best = Math.max(best, contrast(px(grab, x, y), surface));
    }
  }
  return best;
}

/** The active pill's ring against the capsule material just outside it, on the straight top and bottom segments (never
 *  the curved ends). Both rows are located by scanning, since the 1px ring can land on a fractional pixel. */
export function ringContrast(grab: Grab, pill: Box): { top: number; bottom: number } {
  const xs: number[] = [];
  for (let i = 0; i < 9; i += 1) xs.push(pill.left + pill.width * (0.35 + 0.3 * (i / 8)));
  const edge = (yEdge: number, outwardSign: 1 | -1) => {
    const outside = mean(xs.map((x) => px(grab, x, yEdge + outwardSign * 4)));
    let best = 1;
    for (const dy of [-1, 0, 1]) {
      const ring = mean(xs.map((x) => px(grab, x, yEdge + dy)));
      best = Math.max(best, contrast(ring, outside));
    }
    return best;
  };
  return { top: edge(pill.top + 0.5, -1), bottom: edge(pill.bottom - 0.5, 1) };
}

// ---- backdrops ------------------------------------------------------------------------------------------------------

export const BACKDROPS = ["default", "white", "black", "accent", "photo"] as const;
export type Backdrop = (typeof BACKDROPS)[number];

/** A fixed layer behind the nav (z-index 4 < the nav's 5) painting the named hostile backdrop. */
export async function setBackdrop(page: Page, backdrop: Backdrop) {
  await page.evaluate((kind) => {
    document.getElementById("hel1583-backdrop")?.remove();
    if (kind === "default") return;
    const layer = document.createElement("div");
    layer.id = "hel1583-backdrop";
    const accent = getComputedStyle(document.documentElement)
      .getPropertyValue("--app-accent")
      .trim();
    const fills: Record<string, string> = {
      white: "#ffffff",
      black: "#000000",
      accent,
      // A high-frequency black/white checker: the worst case for a blur-backed material (no flat region to sample).
      photo: "repeating-conic-gradient(#ffffff 0 25%, #000000 0 50%) 0 0 / 6px 6px",
    };
    layer.style.cssText = `position:fixed;inset:0;z-index:4;pointer-events:none;background:${fills[kind]}`;
    // A sibling placed just before the nav, in the nav's own stacking context, so the nav's blur samples it.
    const nav = document.querySelector(".bottom-nav")!;
    nav.parentElement!.insertBefore(layer, nav);
  }, backdrop);
  await page.evaluate(
    () => new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r))),
  );
}

export interface ContrastRow {
  backdrop: Backdrop;
  active: string;
  edgeTop: number;
  edgeBottom: number;
  label: number;
  activeGlyph: number;
  minInactiveGlyph: number;
}

export const FLOORS = { edge: 3, label: 4.5, glyph: 3 } as const;
