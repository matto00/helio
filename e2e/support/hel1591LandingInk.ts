import { readFileSync } from "node:fs";

import type { Page } from "@playwright/test";

// HEL-1591: the pixel side of the landing-rectangle check. The committed JPEG is read from disk (never through the
// dev server), decoded in a browser canvas, and compared with a rectangle list passed in by the caller.

// T and F, derived once (2026-12-17) from the twelve committed captures: over the board region outside every rectangle
// grown by 4 CSS px, the 99.9th-percentile max-channel delta from the canvas colour was 25 (light) and 21 (dark), the
// largest delta 27; so T = max(24, 3 x 25) = 75. At T = 75 no gutter 8x8 block held a single pixel above T, so
// F = max(0.05, 3 x 0) = 0.05. (At T = 24 the largest gutter block fraction was 0.125; the gutters are not flat to
// within 24 levels, which is why the formula lifted T.) Never recomputed at run time.

/** Per-pixel max-channel difference from the canvas colour above which a pixel is "ink". */
export const INK_T = 75;
/** A block is ink when more than this fraction of its pixels are above INK_T. */
export const INK_F = 0.05;

/**
 * The v3 shell's board region at 1440x720, in CSS px: right of the context list (ends at x 229), below the tab bar and
 * meta row (end at y 87) and clear of the dismissed banner's place, above the bottom-right zoom control (starts at
 * y 672). Fixed on purpose: a region derived from rects.json would move with a wrong rects.json.
 */
export const BOARD_REGION: [number, number, number, number] = [240, 100, 1440, 668];

export type Rect = [number, number, number, number];

export interface InkReport {
  width: number;
  height: number;
  canvas: [number, number, number];
  gutter: { x: number; y: number } | null;
  /** Ink blocks (block centre, CSS px) that lie inside no rectangle grown by the tolerance. */
  outside: Array<[number, number]>;
  /** Indices of rectangles whose title band holds no ink block. */
  emptyBands: number[];
  inkBlocks: number;
}

export interface InkOptions {
  t?: number;
  f?: number;
  /** The board region [x0, y0, x1, y1] in CSS px that is scanned for ink. */
  region?: [number, number, number, number];
  /** CSS px a rectangle is grown by before an ink block must lie inside one. */
  grow?: number;
  /** CSS px of each rectangle's top edge that must hold ink (its title row). */
  band?: number;
}

export function shotDataUrl(file: string): string {
  return `data:image/jpeg;base64,${readFileSync(file).toString("base64")}`;
}

/** Decodes `url` at device pixels and reports where ink lies relative to `rects` (CSS px, capture is 2x). */
export async function inkReport(
  page: Page,
  url: string,
  rects: Rect[],
  options: InkOptions = {},
): Promise<InkReport> {
  const args = {
    url,
    rects,
    t: options.t ?? INK_T,
    f: options.f ?? INK_F,
    region: options.region ?? BOARD_REGION,
    grow: options.grow ?? 4,
    band: options.band ?? 48,
  };
  return page.evaluate(async ({ url, rects, t, f, region, grow, band }) => {
    const SCALE = 2;
    const BLOCK = 8;
    const GUTTER = 16;
    const img = new Image();
    img.src = url;
    await img.decode();
    const canvas = document.createElement("canvas");
    canvas.width = img.naturalWidth;
    canvas.height = img.naturalHeight;
    const ctx = canvas.getContext("2d", { willReadFrequently: true });
    if (!ctx) throw new Error("no 2d context");
    ctx.drawImage(img, 0, 0);
    const W = canvas.width;
    const H = canvas.height;
    const px = ctx.getImageData(0, 0, W, H).data;

    const dev = rects.map(([x, y, w, h]) => [
      x * SCALE,
      y * SCALE,
      (x + w) * SCALE,
      (y + h) * SCALE,
    ]);
    // The board region is a FIXED box of the v3 shell (not derived from `rects`, which may be the thing that is wrong).
    const [rx0, ry0, rx1, ry1] = region;
    const bx0 = Math.max(0, rx0 * SCALE);
    const by0 = Math.max(0, ry0 * SCALE);
    const bx1 = Math.min(W, rx1 * SCALE);
    const by1 = Math.min(H, ry1 * SCALE);
    const inside = (x: number, y: number, g: number) =>
      dev.some((r) => x >= r[0] - g && x <= r[2] + g && y >= r[1] - g && y <= r[3] + g);

    // The canvas colour: the per-channel median of the first 32x32 device-pixel block wholly outside every rectangle.
    let gutter: { x: number; y: number } | null = null;
    let bg: [number, number, number] = [0, 0, 0];
    search: for (let y = by0; y + GUTTER <= by1; y += BLOCK) {
      for (let x = bx0; x + GUTTER <= bx1; x += BLOCK) {
        const corners = [
          [x, y],
          [x + GUTTER, y],
          [x, y + GUTTER],
          [x + GUTTER, y + GUTTER],
        ];
        if (corners.some(([cx, cy]) => inside(cx, cy, SCALE))) continue;
        const ch: number[][] = [[], [], []];
        for (let yy = y; yy < y + GUTTER; yy++)
          for (let xx = x; xx < x + GUTTER; xx++)
            for (let c = 0; c < 3; c++) ch[c].push(px[(yy * W + xx) * 4 + c]);
        const med = ch.map((a) => a.sort((p, q) => p - q)[a.length >> 1]);
        bg = [med[0], med[1], med[2]];
        gutter = { x: x / SCALE, y: y / SCALE };
        break search;
      }
    }

    const outside: Array<[number, number]> = [];
    const bandInk = rects.map(() => false);
    let inkBlocks = 0;
    if (gutter) {
      for (let y = by0; y + BLOCK <= by1; y += BLOCK) {
        for (let x = bx0; x + BLOCK <= bx1; x += BLOCK) {
          let over = 0;
          for (let yy = y; yy < y + BLOCK; yy++)
            for (let xx = x; xx < x + BLOCK; xx++) {
              const i = (yy * W + xx) * 4;
              const d = Math.max(
                Math.abs(px[i] - bg[0]),
                Math.abs(px[i + 1] - bg[1]),
                Math.abs(px[i + 2] - bg[2]),
              );
              if (d > t) over++;
            }
          if (over <= f * BLOCK * BLOCK) continue;
          inkBlocks++;
          const cx = x + BLOCK / 2;
          const cy = y + BLOCK / 2;
          if (!inside(cx, cy, grow * SCALE)) outside.push([cx / SCALE, cy / SCALE]);
          dev.forEach((r, i) => {
            if (cx >= r[0] && cx <= r[2] && cy >= r[1] && cy <= r[1] + band * SCALE)
              bandInk[i] = true;
          });
        }
      }
    }
    return {
      width: W,
      height: H,
      canvas: bg,
      gutter,
      outside,
      emptyBands: bandInk.flatMap((has, i) => (has ? [] : [i])),
      inkBlocks,
    };
  }, args);
}
