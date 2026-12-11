import { expect, test } from "@playwright/test";
import { loginFor, openBoard, seedBoard } from "./support/hel2029-backgrounds";

// HEL-2029 (final gate round 1): a texture tile must repeat without a visible seam. Measured from rendered pixels: the mean
// absolute difference between two adjacent columns at every tile boundary of the empty right-hand canvas, against the median
// over all adjacent columns of the same strip. A seam shows as a boundary several times the median.

test.setTimeout(120_000);

const TILE: Record<"grain" | "paper", number> = { grain: 180, paper: 240 };
const MAX_SEAM_RATIO = 1.6;
// A faint tile's median column difference is a fraction of one level, so the ratio alone is noise: a boundary also passes
// when it stays under this many levels (the seam this guards was 1.2 to 3.1 levels, an unseamed boundary 0.2).
const SEAM_FLOOR = 0.4;

for (const theme of ["light", "dark"] as const) {
  for (const texture of ["grain", "paper"] as const) {
    test(`texture ${texture} tiles without a seam: ${theme} 1280px`, async ({ page, request }) => {
      await loginFor(page, request, `seam-${texture}-${theme}`);
      const board = await seedBoard(
        request,
        {
          background: "transparent",
          gridBackground: "transparent",
          canvas: { kind: "texture", texture },
        },
        `seam-${texture}-${theme}`,
      );
      await openBoard(page, theme, 1280, board.dashboardId);
      const origin = await page
        .locator(".app-content")
        .evaluate((el) => el.getBoundingClientRect().left);
      const tile = TILE[texture];
      const png = (
        await page.screenshot({ clip: { x: 0, y: 130, width: 1280, height: 400 } })
      ).toString("base64");
      const result = await page.evaluate(
        async ({ b64, originX, tileSize }) => {
          const img = new Image();
          img.src = `data:image/png;base64,${b64}`;
          await img.decode();
          const canvas = document.createElement("canvas");
          canvas.width = img.width;
          canvas.height = img.height;
          const ctx = canvas.getContext("2d")!;
          ctx.drawImage(img, 0, 0);
          const d = ctx.getImageData(0, 0, img.width, img.height).data;
          const lumAt = (x: number, y: number) => {
            const i = (y * img.width + x) * 4;
            return (d[i] + d[i + 1] + d[i + 2]) / 3;
          };
          const colDiff = (x: number) => {
            let sum = 0;
            for (let y = 0; y < img.height; y++) sum += Math.abs(lumAt(x, y) - lumAt(x - 1, y));
            return sum / img.height;
          };
          // The empty canvas right of the panels (panel cards sit left of x = 820).
          const diffs: number[] = [];
          for (let x = 860; x < img.width; x++) diffs.push(colDiff(x));
          const sorted = [...diffs].sort((a, b) => a - b);
          const median = sorted[Math.floor(sorted.length / 2)];
          const seams: number[] = [];
          for (let k = 1; k < 20; k++) {
            const x = Math.round(originX) + k * tileSize;
            if (x >= 860 && x < img.width) seams.push(colDiff(x));
          }
          return { median, seams };
        },
        { b64: png, originX: origin, tileSize: tile },
      );
      console.log(`HEL2029-SEAM ${JSON.stringify({ texture, theme, ...result })}`);
      expect(result.seams.length, "tile boundaries sampled").toBeGreaterThan(0);
      for (const seam of result.seams) {
        expect(seam, "a tile boundary is no louder than its neighbours").toBeLessThan(
          Math.max(MAX_SEAM_RATIO * result.median, SEAM_FLOOR),
        );
      }
    });
  }
}
