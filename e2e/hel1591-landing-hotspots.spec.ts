import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { expect, test, type Page } from "@playwright/test";

// HEL-1591: the RENDERING GUARD for the landing reel's hotspots. It reads rects.json on both sides (the page's
// build reads it too), so it proves the reel places, outlines and exposes what rects.json says, and NOT that
// rects.json matches a capture; that is hel1591-landing-rects.spec.ts's pixel check. Clicks are real (Playwright's
// ordinary, hit-tested click), never dispatched, and elementFromPoint at each hotspot centre must return that `.hot`.

const rects = JSON.parse(
  readFileSync(resolve(__dirname, "../frontend/src/landing/rects.json"), "utf8"),
) as { width: number; height: number; panels: [number, number, number, number][] };

const CASES = [
  "Launch week",
  "Revenue",
  "Open source",
  "Fantasy league",
  "Morning news",
  "Building Helio",
];

/** The element hit-testing returns at the centre of `.hot[index]` is that hotspot. */
const topAtCentre = (page: Page, selector: string, index: number) =>
  page
    .locator(selector)
    .nth(index)
    .evaluate((el) => {
      const b = el.getBoundingClientRect();
      return document.elementFromPoint(b.x + b.width / 2, b.y + b.height / 2) === el;
    });

/**
 * The open `.hint` ignores the pointer (pointer-events: none), so hit-testing cannot see it. It paints above the
 * hotspot when its z-index is at least the hotspot's and it comes later in the DOM; it is also centred on the hotspot.
 */
const hintPaintsAboveHotspot = (page: Page, index: number) =>
  page.evaluate((i) => {
    const hint = document.querySelector(".hint");
    const hot = document.querySelectorAll(".hot")[i];
    if (!hint || !hot) return false;
    const z = (e: Element) => Number(getComputedStyle(e).zIndex);
    const h = hint.getBoundingClientRect();
    const b = hot.getBoundingClientRect();
    const centred =
      Math.abs(h.x + h.width / 2 - (b.x + b.width / 2)) < 1.5 &&
      Math.abs(h.y + h.height / 2 - (b.y + b.height / 2)) < 1.5;
    const later = !!(hot.compareDocumentPosition(hint) & Node.DOCUMENT_POSITION_FOLLOWING);
    return centred && later && z(hint) >= z(hot);
  }, index);

const SIZES = [
  { name: "desktop", width: 1440, height: 900, colorScheme: "light" as const },
  { name: "desktop dark", width: 1440, height: 900, colorScheme: "dark" as const },
  { name: "phone", width: 390, height: 844, colorScheme: "light" as const },
];

for (const size of SIZES) {
  test.describe(`HEL-1591 rendering guard, ${size.name}`, () => {
    test.use({
      viewport: { width: size.width, height: size.height },
      colorScheme: size.colorScheme,
      contextOptions: { reducedMotion: "reduce" },
    });

    for (const label of CASES) {
      test(`${label}: real click opens each hint above its hotspot, at the rects.json box`, async ({
        page,
      }) => {
        await page.goto("/");
        await page.locator("#cases .case", { hasText: label }).click();
        const hots = page.locator(".hot");
        expect(rects.panels.length, "rects.json holds four rectangles").toBe(4);
        await expect(hots).toHaveCount(4);
        for (let p = 0; p < 4; p++) {
          await hots.nth(p).scrollIntoViewIfNeeded();
          expect(
            await topAtCentre(page, ".hot", p),
            `${label} hotspot ${p + 1} is hit-testable`,
          ).toBe(true);
          await hots.nth(p).click();
          await expect(hots.nth(p)).toHaveAttribute("aria-expanded", "true");
          const outline = await hots.nth(p).evaluate((el) => getComputedStyle(el).outlineStyle);
          expect(outline, `${label} hotspot ${p + 1}: outlined`).not.toBe("none");

          const frame = await page.locator("#frame").boundingBox();
          const box = await hots.nth(p).boundingBox();
          if (!frame || !box) throw new Error("no frame or hotspot box");
          const k = frame.width / rects.width;
          const [x, y, w, h] = rects.panels[p];
          const want = [frame.x + x * k, frame.y + y * k, w * k, h * k];
          [box.x, box.y, box.width, box.height].forEach((v, i) =>
            expect(Math.abs(v - want[i]), `${label} hotspot ${p + 1} box`).toBeLessThan(1.5),
          );

          expect(
            await hintPaintsAboveHotspot(page, p),
            `${label} hint ${p + 1} paints above its hotspot`,
          ).toBe(true);
        }

        // No hotspot box overlaps the reel's controls (case pills, progress bar).
        const overlaps = await page.evaluate(() => {
          const boxes = (sel: string) =>
            Array.from(document.querySelectorAll(sel)).map((e) => e.getBoundingClientRect());
          const hit = (a: DOMRect, b: DOMRect) =>
            a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;
          const controls = [...boxes("#cases .case"), ...boxes("#progress")];
          return boxes(".hot").flatMap((h, i) => (controls.some((c) => hit(h, c)) ? [i] : []));
        });
        expect(overlaps, `${label}: hotspots overlapping the reel controls`).toEqual([]);
      });
    }
  });
}
