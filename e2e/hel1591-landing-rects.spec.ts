import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { expect, test } from "@playwright/test";

import { type Rect, inkReport, shotDataUrl } from "./support/hel1591LandingInk";

// HEL-1591: do the landing page's panel rectangles (frontend/src/landing/rects.json) sit on the panels in the committed
// captures? This is the pixel check, the proof (standing constraint C1). Each of the twelve committed JPEGs is read
// from disk and decoded in a browser canvas at 2x. The canvas colour is the median of a gutter block outside every
// rectangle. The board area (the rectangles' bounding box, grown by `margin` CSS px) is cut into 8x8 device-pixel
// blocks; a block is ink when more than F of its pixels differ from the canvas colour by more than T. Asserted:
// exactly four rectangles first; every ink block lies in a rectangle grown by 4 CSS px; every rectangle's top 48 CSS
// px holds ink. T and F are FIXED constants (support/hel1591LandingInk.ts), derived once from the committed captures
// and never recomputed here: the capture user's canvas is `plain`, so a gutter holds only JPEG noise.
// Limit: a rectangle that is too LARGE still passes (no card edge exists to find); the capture run's own 1px DOM
// measurement of every capture (capture.mjs, `writeRects`) guards that case.
// The rendering guard (hotspots are clickable and sit on rects.json) is hel1591-landing-hotspots.spec.ts; it reads
// rects.json on both sides and so is not evidence that rects.json matches a capture.

const ROOT = resolve(__dirname, "..");
const RECTS_FILE =
  process.env.HEL1591_RECTS_FILE ?? resolve(ROOT, "frontend/src/landing/rects.json");
const SHOTS_DIR = process.env.HEL1591_SHOTS_DIR ?? resolve(ROOT, "frontend/src/landing/shots");

const CASES = ["launch", "revenue", "oss", "fantasy", "news", "helio"];

const rects = JSON.parse(readFileSync(RECTS_FILE, "utf8")) as {
  width: number;
  height: number;
  panels: Rect[];
};

test.describe("HEL-1591 landing rectangles match the committed captures (pixel check)", () => {
  for (const key of CASES) {
    for (const theme of ["light", "dark"]) {
      test(`${key}/${theme}`, async ({ page }) => {
        const label = `${key}/${theme}`;
        expect(rects.panels.length, `${label}: assertion 1, rects.json holds four rectangles`).toBe(
          4,
        );
        const report = await inkReport(
          page,
          shotDataUrl(resolve(SHOTS_DIR, `uc-${key}-${theme}.jpg`)),
          rects.panels,
        );
        expect([report.width, report.height], `${label}: capture is 1440x720 at 2x`).toEqual([
          rects.width * 2,
          rects.height * 2,
        ]);
        expect(report.gutter, `${label}: a gutter outside every rectangle exists`).not.toBeNull();
        expect(
          report.outside.slice(0, 5),
          `${label}: assertion 4, panel content lies outside every rectangle (first block centres, CSS px)`,
        ).toEqual([]);
        expect(
          report.emptyBands,
          `${label}: assertion 4, rectangle index holds no panel content in its title band`,
        ).toEqual([]);
        expect(report.inkBlocks, `${label}: the capture holds panel content`).toBeGreaterThan(20);
      });
    }
  }
});
