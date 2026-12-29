import { expect, test } from "@playwright/test";
import { CONTRACT_RATIO } from "../frontend/src/theme/contrastFloor";
import { evidencePath } from "./support/evidencePath";
import { uploadSolidImage } from "./support/hel2083-image";
import { NIGHTLY } from "./support/nightly";
import {
  BODY_TEXT,
  MAX_DELTA,
  THEME_BASE,
  cardPatch,
  contrast,
  loginFor,
  meanColor,
  mix,
  openBoard,
  parseCssColor,
  seedBoard,
  type Rgb,
} from "./support/hel2029-backgrounds";

// HEL-2083 D5 -- an uploaded image is always strong: over a near-black and a near-white image, in both themes at 1280 and
// 390 px, the scrim is painted (the pixel inside a card is the 82% scrim composite over the image pixel), body, muted and
// tone text of the cards meet 4.5:1 against that painted pixel, and the out-of-panel empty state sits on an opaque
// `--app-bg` plate. Mutation (recorded in mutations.md): dropping the image scrim turns the composite check red.

test.setTimeout(120_000);

const CSRF = { "X-Helio-Requested-With": "1" };
const IMAGES: Record<string, Rgb> = { black: [4, 4, 4], white: [251, 251, 251] };

for (const [imageName, pixel] of Object.entries(IMAGES)) {
  for (const theme of ["light", "dark"] as const) {
    for (const width of [1280, 390]) {
      // At 390 px one image per theme stays on pull requests (HEL-2299): black in light, white in dark. The nightly run
      // holds the other two.
      if ((width !== 390 || imageName === (theme === "light" ? "black" : "white")) === NIGHTLY)
        continue;
      test(
        `${imageName} image, ${theme} theme, ${width}px: scrim, text floors and the out-of-panel plate`,
        {
          tag: "@nightly",
        },
        async ({ page, request }) => {
          await loginFor(page, request, `image-read-${imageName}-${theme}-${width}`);
          const board = await seedBoard(
            request,
            { background: "transparent", gridBackground: "transparent" },
            "image-read",
          );
          const uploadId = await uploadSolidImage(request, pixel);
          const canvas = { kind: "image", uploadId, fit: "cover" };
          const patched = await request.patch(`/api/dashboards/${board.dashboardId}`, {
            data: {
              appearance: { background: "transparent", gridBackground: "transparent", canvas },
            },
            headers: CSRF,
          });
          expect(patched.status(), await patched.text()).toBe(200);
          const empty = await (
            await request.post("/api/dashboards", {
              data: { name: "hel2083 empty" },
              headers: CSRF,
            })
          ).json();
          const emptyPatched = await request.patch(
            `/api/dashboards/${(empty as { id: string }).id}`,
            {
              data: {
                appearance: { background: "transparent", gridBackground: "transparent", canvas },
              },
              headers: CSRF,
            },
          );
          expect(emptyPatched.status()).toBe(200);

          await openBoard(page, theme, width, board.dashboardId);
          const shell = page.locator(".app-shell");
          await expect(shell).toHaveAttribute("data-dashboard-canvas", "image");
          await expect(shell).toHaveAttribute("data-dashboard-scrim", "");
          await page.waitForFunction(
            (id) =>
              Array.from(document.querySelectorAll(".app-content")).some((el) =>
                getComputedStyle(el).backgroundImage.includes(id),
              ),
            uploadId,
          );
          await page.waitForTimeout(800);

          // The pixel inside a card: the scrim composite 0.82 * app-bg + 0.18 * image pixel (what a mutation removing the
          // scrim breaks).
          const card = page.locator(".panel-grid-card").first();
          const patch = await cardPatch(page, card);
          const expected = mix(THEME_BASE[theme], pixel, 0.18);
          console.log(
            `HEL2083-READ ${JSON.stringify({ imageName, theme, width, patch, expected })}`,
          );
          expect(MAX_DELTA(patch, expected), "scrim composite").toBeLessThanOrEqual(4);

          // Text the cards consume: body, muted and tone colours against the painted pixel.
          const colors = await card.evaluate((el) => {
            const style = getComputedStyle(el);
            const body = el.querySelector("p");
            return {
              body: body ? getComputedStyle(body).color : "",
              muted: style.getPropertyValue("--app-text-muted").trim(),
              success: style.getPropertyValue("--panel-tone-success").trim(),
              warning: style.getPropertyValue("--panel-tone-warning").trim(),
              error: style.getPropertyValue("--panel-tone-error").trim(),
            };
          });
          const markdown = page
            .locator(".panel-grid-card", { hasText: "Readable body text" })
            .first();
          const markdownPatch = await cardPatch(page, markdown);
          const bodyColor = await markdown.evaluate(
            (el) => getComputedStyle(el.querySelector("p")!).color,
          );
          expect(
            contrast(parseCssColor(bodyColor), markdownPatch),
            "markdown body",
          ).toBeGreaterThanOrEqual(CONTRACT_RATIO);
          expect(contrast(BODY_TEXT[theme], patch), "default body text").toBeGreaterThanOrEqual(
            CONTRACT_RATIO,
          );
          for (const key of ["muted", "success", "warning", "error"] as const) {
            expect(contrast(parseCssColor(colors[key]), patch), key).toBeGreaterThanOrEqual(
              CONTRACT_RATIO,
            );
          }
          await page.screenshot({
            path: evidencePath("HEL-2083", `${imageName}-${theme}-${width}.png`),
          });

          // The out-of-panel empty state: an opaque `--app-bg` plate carries its text.
          await page.goto(`/dashboards/${(empty as { id: string }).id}`);
          const plate = page.locator(".ui-empty-state").first();
          await expect(plate).toBeVisible({ timeout: 30_000 });
          await page.waitForTimeout(500);
          const plateInfo = await plate.evaluate((el) => {
            const title = el.querySelector(".ui-empty-state__title");
            return {
              background: getComputedStyle(el).backgroundColor,
              title: title ? getComputedStyle(title).color : "",
            };
          });
          const plateColor = parseCssColor(plateInfo.background);
          expect(
            MAX_DELTA(plateColor, THEME_BASE[theme]),
            "plate is the theme background",
          ).toBeLessThanOrEqual(2);
          expect(
            contrast(parseCssColor(plateInfo.title), plateColor),
            "empty state text on its plate",
          ).toBeGreaterThanOrEqual(CONTRACT_RATIO);
          const box = await plate.boundingBox();
          if (box !== null) {
            const inside = await meanColor(page, {
              x: box.x + 3,
              y: box.y + 3,
              width: 4,
              height: 4,
            });
            expect(
              MAX_DELTA(inside, THEME_BASE[theme]),
              "pixel under the plate text",
            ).toBeLessThanOrEqual(4);
          }
          await page.screenshot({
            path: evidencePath("HEL-2083", `empty-${imageName}-${theme}-${width}.png`),
          });
        },
      );
    }
  }
}
