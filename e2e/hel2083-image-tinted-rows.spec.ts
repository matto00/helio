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

// HEL-2083 skeptic final 1 -- the cross-filter indicator, a TINTED row of `.panel-list` that sits straight on the canvas
// (an accent wash). On an image canvas it keeps its tint over an opaque `--app-bg`. Measured from rendered pixels: the
// pixel inside the row is the theme base plus its small tint (never the image), and every text the row paints meets 4.5:1
// against that pixel, over a black and a white image in both themes at 1280 px. The row is the real component, reached
// through a real pie-slice click, Inspect and "Filter dashboard". The other tinted row, the panel-list error state, is
// measured on the same two images by `hel2103-gradient-error-banner.spec.ts` (HEL-2299).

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
    // Desktop only: the phone row is the same plate, set the same way.
    for (const width of [1280]) {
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
        await openBoard(page, theme, width, board.dashboardId);
        await expect(page.locator(".app-shell")).toHaveAttribute("data-dashboard-canvas", "image");

        const card = page.locator(".panel-grid-card", {
          has: page.getByRole("heading", { name: "hel2029 chart" }),
        });
        await card.scrollIntoViewIfNeeded();
        await expect(card.locator(".chart-panel__canvas canvas").first()).toBeVisible();
        await page.waitForTimeout(1500);
        await clickPieChart(card, page);
        const dialog = page.getByRole("dialog", { name: "Inspect hel2029 chart" });
        await expect(dialog).toBeVisible();
        await dialog.getByRole("button", { name: /^Filter by day = / }).click();
        await expect(dialog).toBeHidden();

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
    }
  }
}
