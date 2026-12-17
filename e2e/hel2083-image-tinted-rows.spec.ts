import { expect, test, type Locator, type Page } from "@playwright/test";
import { CONTRACT_RATIO } from "../frontend/src/theme/contrastFloor";
import { evidencePath } from "./support/evidencePath";
import { uploadSolidImage } from "./support/hel2083-image";
import { clickPieChart } from "./support/hel588-cross-filter-panels";
import {
  MAX_DELTA,
  NONE,
  THEME_BASE,
  TINT_ALLOWANCE,
  contrast,
  loginFor,
  meanColor,
  openBoard,
  parseCssColor,
  seedBoard,
  type Rgb,
} from "./support/hel2029-backgrounds";

// HEL-2083 skeptic final 1 -- the two TINTED rows of `.panel-list` that sit straight on the canvas: the cross-filter
// indicator (an accent wash) and the panel-list error state (an error wash with a Retry button). On an image canvas each
// keeps its tint over an opaque `--app-bg`. Measured from rendered pixels: the pixel inside the row is the theme base plus
// its small tint (never the image), and every text the row paints meets 4.5:1 against that pixel, over a black and a
// white image in both themes at 1280 and 390 px. The cross-filter row is the real component, reached through a real
// pie-slice click, Inspect and "Filter dashboard"; the error row is the real component under a 500 from the panel list.

test.setTimeout(120_000);

const CSRF = { "X-Helio-Requested-With": "1" };
const IMAGES: Record<string, Rgb> = { black: [4, 4, 4], white: [251, 251, 251] };

async function seedImageBoard(page: Page, label: string, pixel: Rgb) {
  const board = await seedBoard(page.request, NONE, label);
  const uploadId = await uploadSolidImage(page.request, pixel);
  const res = await page.request.patch(`/api/dashboards/${board.dashboardId}`, {
    data: { appearance: { ...NONE, canvas: { kind: "image", uploadId, fit: "cover" } } },
    headers: CSRF,
  });
  expect(res.status(), await res.text()).toBe(200);
  return board;
}

/** The row's pixel (left padding, no ink) is the theme base plus its tint, and every `texts` colour passes on it. */
async function expectTintedRow(
  page: Page,
  row: Locator,
  theme: "light" | "dark",
  texts: Locator[],
  name: string,
) {
  await row.scrollIntoViewIfNeeded();
  await expect(row, name).toBeVisible();
  const box = (await row.boundingBox())!;
  const pixel = await meanColor(page, {
    x: box.x + 4,
    y: box.y + box.height / 2 - 2,
    width: 4,
    height: 4,
  });
  console.log(`HEL2083-TINTED ${name} ${theme} pixel=${JSON.stringify(pixel)}`);
  expect(MAX_DELTA(pixel, THEME_BASE[theme]), `${name}: opaque base plus tint`).toBeLessThanOrEqual(
    TINT_ALLOWANCE,
  );
  for (const [i, text] of texts.entries()) {
    const color = parseCssColor(await text.evaluate((el) => getComputedStyle(el).color));
    expect(contrast(color, pixel), `${name} text ${i}`).toBeGreaterThanOrEqual(CONTRACT_RATIO);
  }
}

for (const [imageName, pixel] of Object.entries(IMAGES)) {
  for (const theme of ["light", "dark"] as const) {
    for (const width of [1280, 390]) {
      test(`cross-filter indicator plate: ${imageName} image, ${theme}, ${width}px`, async ({
        page,
        request,
      }) => {
        await loginFor(page, request, `image-xf-${imageName}-${theme}-${width}`);
        const board = await seedImageBoard(page, `image-xf-${imageName}`, pixel);
        const panels = (await (
          await request.get(`/api/dashboards/${board.dashboardId}/panels`)
        ).json()) as { items: { id: string; title: string }[] };
        const chart = panels.items.find((p) => p.title === "hel2029 chart")!;
        const patched = await request.patch(`/api/panels/${chart.id}`, {
          data: {
            appearance: {
              background: "transparent",
              color: "inherit",
              transparency: 0,
              chart: {
                seriesColors: [],
                legend: { show: true, position: "top" },
                tooltip: { enabled: true },
                axisLabels: { x: { show: true }, y: { show: true } },
                chartType: "pie",
              },
            },
          },
          headers: CSRF,
        });
        expect(patched.status(), await patched.text()).toBe(200);
        // The pie-slice click and Inspect are the desktop interaction; the filter lives in the panels slice, so the phone
        // case sets it at 1280 and then narrows the window (the phone shell re-renders the same `PanelList`).
        await openBoard(page, theme, 1280, board.dashboardId);
        await expect(page.locator(".app-shell")).toHaveAttribute("data-dashboard-canvas", "image");

        const card = page.locator(".panel-grid-card", {
          has: page.getByRole("heading", { name: "hel2029 chart" }),
        });
        // On the phone stack the card mounts its chart lazily as it scrolls in: bring it in and let it settle first.
        await card.scrollIntoViewIfNeeded();
        await expect(card.locator(".chart-panel__canvas canvas").first()).toBeVisible();
        await page.waitForTimeout(1500);
        await clickPieChart(card, page);
        const dialog = page.getByRole("dialog", { name: "Inspect hel2029 chart" });
        await expect(dialog).toBeVisible();
        await dialog.getByRole("button", { name: /^Filter by day = / }).click();
        await expect(dialog).toBeHidden();
        if (width < 600) {
          await page.setViewportSize({ width, height: 844 });
          await page.waitForTimeout(800);
        }

        const indicator = page.locator(".cross-filter-indicator");
        await expect(indicator).toBeVisible();
        await expectTintedRow(
          page,
          indicator,
          theme,
          [
            indicator.locator(".cross-filter-indicator__text"),
            indicator.locator(".cross-filter-indicator__value"),
            indicator.getByRole("button", { name: "Clear cross-filter" }),
          ],
          "cross-filter indicator",
        );
        await page.screenshot({
          path: evidencePath("HEL-2083", `cross-filter-${imageName}-${theme}-${width}.png`),
        });
      });

      test(`panel-list error plate: ${imageName} image, ${theme}, ${width}px`, async ({
        page,
        request,
      }) => {
        await loginFor(page, request, `image-err-${imageName}-${theme}-${width}`);
        const board = await seedImageBoard(page, `image-err-${imageName}`, pixel);
        // The shell must paint the image canvas (the dashboard list is not under the mock); only the panel list fails.
        // HEL-2171: the app's panel-list read carries `?limit=200`, so the matcher accepts a query string.
        await page.route(
          new RegExp(`/api/dashboards/${board.dashboardId}/panels(\\?.*)?$`),
          (route) =>
            route.request().method() === "GET"
              ? route.fulfill({
                  status: 500,
                  contentType: "application/json",
                  body: JSON.stringify({ message: "boom" }),
                })
              : route.continue(),
        );
        await page.setViewportSize({ width, height: width < 600 ? 844 : 900 });
        await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
        await page.goto(`/dashboards/${board.dashboardId}`);
        const banner = page.locator(".panel-list > .status-message--error");
        await expect(banner).toBeVisible({ timeout: 30_000 });
        await expect(page.locator(".app-shell")).toHaveAttribute("data-dashboard-canvas", "image");
        await page.waitForTimeout(800);
        await expectTintedRow(
          page,
          banner,
          theme,
          [banner.locator(".status-message__text"), banner.getByRole("button", { name: /retry/i })],
          "panel-list error state",
        );
        await page.screenshot({
          path: evidencePath("HEL-2083", `panel-error-${imageName}-${theme}-${width}.png`),
        });
      });
    }
  }
}
